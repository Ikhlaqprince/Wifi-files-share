package com.wififilemanager

import android.content.Context
import android.os.Environment
import fi.iki.elonen.NanoHTTPD
import java.io.*
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WiFiFileServer(private val ctx: Context, port: Int) : NanoHTTPD(port) {

    // ---------- Root path helper ----------
    private fun rootPath(query: Map<String, List<String>>): File {
        val which = query["root"]?.firstOrNull() ?: "internal"
        return when (which) {
            "sd" -> {
                val sd = System.getenv("EXTERNAL_STORAGE2")
                    ?: "/storage/sdcard1"
                val f = File(sd)
                if (f.exists()) f else Environment.getExternalStorageDirectory()
            }
            else -> Environment.getExternalStorageDirectory()
        }
    }

    // Resolve user-relative path safely
    private fun resolveSafe(root: File, rel: String): File {
        val clean = rel.trimStart('/')
        val f = File(root, clean)
        val canonRoot = root.canonicalFile
        val canonF = f.canonicalFile
        val rootPath = canonRoot.path.trimEnd(File.separatorChar)
        val candidatePath = canonF.path
        if (candidatePath != rootPath &&
            !candidatePath.startsWith(rootPath + File.separator)
        ) return canonRoot
        return canonF
    }

    override fun serve(session: IHTTPSession): Response {
        try {
            val uri = session.uri
            val q = session.parameters
            val root = rootPath(q)
            val rel = q["path"]?.firstOrNull() ?: ""

            return when {
                uri == "/" || uri == "/index.html" -> serveIndex(root, rel)
                uri == "/list" -> serveIndex(root, rel)
                uri == "/download" -> serveDownload(root, rel, q)
                uri == "/upload" -> serveUpload(session, root, rel)
                uri == "/delete" -> serveDelete(root, q)
                uri == "/rename" -> serveRename(root, q)
                uri == "/zip" -> serveZip(root, q)
                else -> newFixedLengthResponse(
                    Response.Status.NOT_FOUND, "text/plain", "Not found"
                )
            }
        } catch (e: Exception) {
            return newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR, "text/plain",
                "Error: ${e.message}"
            )
        }
    }

    // -------------------- LIST / INDEX --------------------
    private fun serveIndex(root: File, rel: String): Response {
        val current = resolveSafe(root, rel)
        val deviceName = ServerPrefs.getDeviceName(ctx)
        val allowUp = ServerPrefs.getAllowUpload(ctx)
        val allowDel = ServerPrefs.getAllowDelete(ctx)
        val allowRen = ServerPrefs.getAllowRename(ctx)
        val allowZip = ServerPrefs.getAllowZip(ctx)

        val parentRel = if (current.canonicalPath == root.canonicalPath) null else {
            val p = current.parentFile ?: return newFixedLengthResponse("")
            p.absolutePath.removePrefix(root.absolutePath).trimStart('/')
        }

        val entries = (current.listFiles() ?: emptyArray())
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))

        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset='utf-8'>")
        sb.append("<meta name='viewport' content='width=device-width,initial-scale=1'>")
        sb.append("<title>$deviceName • WiFi File Manager</title>")
        sb.append("""
            <style>
            *{box-sizing:border-box}
            body{font-family:-apple-system,Roboto,Arial;margin:0;background:#0f172a;color:#e2e8f0}
            header{padding:12px 16px;background:#1e293b;border-bottom:1px solid #334155;display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px}
            h1{margin:0;font-size:16px}
            .sub{font-size:11px;color:#94a3b8}
            .root-tabs a{color:#38bdf8;text-decoration:none;margin-right:12px;font-size:13px;padding:4px 8px;border-radius:6px}
            .root-tabs a.active{background:#38bdf8;color:#0f172a;font-weight:bold}
            .wrap{display:grid;grid-template-columns:1fr;gap:16px;padding:16px}
            @media(min-width:900px){.wrap{grid-template-columns:2fr 1fr}}
            .card{background:#1e293b;border:1px solid #334155;border-radius:10px;padding:12px}
            .card h2{margin:0 0 8px 0;font-size:14px;color:#94a3b8;text-transform:uppercase;letter-spacing:.5px}
            table{width:100%;border-collapse:collapse}
            td,th{padding:8px;border-bottom:1px solid #334155;font-size:13px;text-align:left}
            th{color:#94a3b8;font-size:11px;text-transform:uppercase}
            tr:hover{background:#243449}
            a{color:#38bdf8;text-decoration:none}
            .badge{background:#334155;color:#cbd5e1;border-radius:6px;font-size:10px;padding:2px 6px;margin-left:6px}
            .toolbar{display:flex;flex-wrap:wrap;gap:6px;margin-bottom:8px}
            .btn{background:#38bdf8;color:#0f172a;border:none;padding:8px 12px;border-radius:6px;font-weight:bold;font-size:12px;cursor:pointer}
            .btn-sec{background:#334155;color:#e2e8f0}
            .btn-danger{background:#ef4444;color:white}
            input[type=file], input[type=text]{color:#e2e8f0;background:#0f172a;border:1px solid #334155;border-radius:6px;padding:6px;font-size:12px;width:100%}
            .upload-form button{margin-top:6px}
            .crumbs{font-size:12px;color:#94a3b8;margin-bottom:8px;word-break:break-all}
            .empty{padding:24px;text-align:center;color:#64748b}
            .file-name{display:flex;align-items:center;gap:8px}
            .icon{width:20px;text-align:center}
            </style>
        """.trimIndent())
        sb.append("</head><body>")

        sb.append("<header>")
        sb.append("<div><h1>📶 $deviceName</h1>")
        sb.append("<div class='sub'>WiFi File Manager</div></div>")
        sb.append("<div class='root-tabs'>")
        sb.append("<a href='/?root=internal' class='${if (root.name == "0") "active" else ""}'>Internal</a>")
        sb.append("<a href='/?root=sd' class='${if (root.name != "0") "active" else ""}'>SD Card</a>")
        sb.append("</div></header>")

        sb.append("<div class='wrap'>")

        // ---- LEFT: file manager ----
        sb.append("<div class='card'>")
        sb.append("<h2>📂 File Manager</h2>")

        val rootKey = if (root.name == "0") "internal" else "sd"
        val crumbs = buildString {
            append("<a href='/?root=$rootKey'>/</a> ")
            var acc = ""
            for (seg in rel.trim('/').split('/').filter { it.isNotBlank() }) {
                acc = if (acc.isEmpty()) seg else "$acc/$seg"
                append(" / <a href='/?root=$rootKey&path=${url(acc)}'>$seg</a>")
            }
        }
        sb.append("<div class='crumbs'>$crumbs</div>")

        sb.append("<form id='opform' method='post'>")
        sb.append("<div class='toolbar'>")
        if (allowRen) sb.append("<button class='btn btn-sec' type='button' onclick=\"doRename('$rootKey')\">✏ Rename</button>")
        if (allowDel) sb.append("<button class='btn btn-danger' type='button' onclick=\"doDelete('$rootKey')\">🗑 Delete</button>")
        if (allowZip) sb.append("<button class='btn' type='button' onclick=\"doZip('$rootKey')\">📦 ZIP selected</button>")
        sb.append("</div>")

        sb.append("<table><thead><tr>")
        sb.append("<th style='width:24px'><input type='checkbox' onclick='toggleAll(this)'></th>")
        sb.append("<th>Name</th><th>Size</th><th>Actions</th>")
        sb.append("</tr></thead><tbody>")

        if (parentRel != null) {
            sb.append("<tr><td></td><td colspan='3'>📁 <a href='/?root=$rootKey&path=${url(parentRel)}'>.. (parent)</a></td></tr>")
        }
        if (entries.isEmpty()) {
            sb.append("<tr><td colspan='4' class='empty'>Empty folder</td></tr>")
        }
        for (f in entries) {
            val name = f.name
            val childRel = if (rel.isBlank()) name else "$rel/$name"
            val icon = if (f.isDirectory) "📁" else fileIcon(name)
            val size = if (f.isDirectory) "-" else humanSize(f.length())
            sb.append("<tr>")
            sb.append("<td><input type='checkbox' class='rowchk' value='${childRel.replace("&", "&amp;").replace("'", "&#39;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")}'></td>")
            sb.append("<td><div class='file-name'><span class='icon'>$icon</span>")
            if (f.isDirectory) {
                sb.append("<a href='/?root=$rootKey&path=${url(childRel)}'>$name/</a>")
            } else {
                sb.append("<span>$name</span>")
            }
            sb.append("</div></td>")
            sb.append("<td>$size</td>")
            sb.append("<td>")
            if (!f.isDirectory) {
                sb.append("<a href='/download?root=$rootKey&path=${url(childRel)}'>Download</a>")
            }
            sb.append("</td></tr>")
        }
        sb.append("</tbody></table>")
        sb.append("</form>")
        sb.append("</div>") // card

        // ---- RIGHT: uploader ----
        sb.append("<div class='card'>")
        sb.append("<h2>⬆ Upload file</h2>")
        if (allowUp) {
            sb.append("<form class='upload-form' method='post' action='/upload?root=$rootKey&path=${url(rel)}' enctype='multipart/form-data'>")
            sb.append("<input type='file' name='file' required>")
            sb.append("<button class='btn' type='submit'>Upload to current folder</button>")
            sb.append("</form>")
        } else {
            sb.append("<div class='empty'>Upload disabled by host.</div>")
        }

        sb.append("<h2 style='margin-top:16px'>ℹ Info</h2>")
        sb.append("<div class='sub'>Host: $deviceName<br>")
        sb.append("Permissions: ")
        sb.append(if (allowUp) "Upload " else "")
        sb.append(if (allowDel) "Delete " else "")
        sb.append(if (allowRen) "Rename " else "")
        sb.append(if (allowZip) "Zip " else "")
        sb.append("</div>")
        sb.append("</div>") // card

        sb.append("</div>") // wrap

        // small JS
        sb.append("""
            <script>
            function toggleAll(cb){document.querySelectorAll('.rowchk').forEach(c=>c.checked=cb.checked)}
            function selected(){return Array.from(document.querySelectorAll('.rowchk:checked')).map(c=>c.value)}
            function doRename(rootKey){
              const s=selected(); if(s.length!==1){alert('Select exactly 1 item');return}
              const nn=prompt('New name:'); if(!nn)return;
              const f=document.createElement('form'); f.method='POST'; f.action='/rename';
              f.innerHTML='<input name=root value="'+rootKey+'"><input name=path value="'+s[0]+'"><input name=newname value="'+nn+'">';
              document.body.appendChild(f); f.submit();
            }
            function doDelete(rootKey){
              const s=selected(); if(s.length===0){alert('Select files');return}
              if(!confirm('Delete '+s.length+' item(s)?'))return;
              const f=document.createElement('form'); f.method='POST'; f.action='/delete';
              f.innerHTML='<input name=root value="'+rootKey+'"><input name=paths value="'+s.join('|')+'">';
              document.body.appendChild(f); f.submit();
            }
            function doZip(rootKey){
              const s=selected(); if(s.length===0){alert('Select files to zip');return}
              const f=document.createElement('form'); f.method='POST'; f.action='/zip';
              f.innerHTML='<input name=root value="'+rootKey+'"><input name=paths value="'+s.join('|')+'">';
              document.body.appendChild(f); f.submit();
            }
            </script>
        """.trimIndent())
        sb.append("</body></html>")

        return newFixedLengthResponse(
            Response.Status.OK, "text/html; charset=utf-8", sb.toString()
        )
    }

    private fun fileIcon(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg","jpeg","png","gif","webp","bmp" -> "🖼"
            "mp4","mkv","mov","avi" -> "🎬"
            "mp3","wav","flac","ogg" -> "🎵"
            "pdf" -> "📕"
            "zip","rar","7z","tar","gz" -> "📦"
            "apk" -> "🤖"
            "txt","log","md" -> "📄"
            "doc","docx" -> "📝"
            "xls","xlsx" -> "📊"
            "ppt","pptx" -> "📽"
            else -> "📄"
        }
    }

    private fun humanSize(b: Long): String {
        var v = b.toDouble(); val u = arrayOf("B","KB","MB","GB","TB")
        var i = 0
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return String.format("%.1f %s", v, u[i])
    }

    private fun url(s: String): String {
        return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }

    // -------------------- DOWNLOAD --------------------
    private fun serveDownload(
        root: File, rel: String, q: Map<String, List<String>>
    ): Response {
        val target = resolveSafe(root, rel)
        if (!target.exists() || target.isDirectory) {
            return newFixedLengthResponse(
                Response.Status.NOT_FOUND, "text/plain", "File not found"
            )
        }
        val fis = FileInputStream(target)
        val mime = session_mimeFor(target.name)
        val resp = newChunkedResponse(Response.Status.OK, mime, fis)
        resp.addHeader(
            "Content-Disposition",
            "attachment; filename=\"${target.name.replace("\"", "")}\""
        )
        return resp
    }

    private fun session_mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg","jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "txt" -> "text/plain"
            "html" -> "text/html"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    // -------------------- UPLOAD --------------------
    private fun serveUpload(
        session: IHTTPSession, root: File, rel: String
    ): Response {
        if (!ServerPrefs.getAllowUpload(ctx)) {
            return newFixedLengthResponse(
                Response.Status.FORBIDDEN, "text/plain", "Upload disabled"
            )
        }
        val folder = resolveSafe(root, rel)
        if (!folder.isDirectory) folder.mkdirs()
        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            return newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR, "text/plain", "Parse error"
            )
        }
        val tmpPath = files["file"] ?: return redirectBack(root, rel)
        val orig = session.parameters["file"]?.firstOrNull() ?: "upload.bin"
        val safeName = File(orig).name
        val dst = File(folder, safeName)
        try {
            File(tmpPath).copyTo(dst, overwrite = true)
        } catch (_: Exception) {}
        return redirectBack(root, rel)
    }

    private fun redirectBack(root: File, rel: String): Response {
        val rootKey = if (root.name == "0") "internal" else "sd"
        val r = newFixedLengthResponse(
            Response.Status.REDIRECT, "text/plain", ""
        )
        r.addHeader("Location", "/?root=$rootKey&path=${url(rel)}")
        return r
    }

    // -------------------- DELETE --------------------
    private fun serveDelete(root: File, q: Map<String, List<String>>): Response {
        if (!ServerPrefs.getAllowDelete(ctx)) {
            return newFixedLengthResponse(
                Response.Status.FORBIDDEN, "text/plain", "Delete disabled"
            )
        }
        val paths = q["paths"]?.firstOrNull() ?: ""
        for (p in paths.split('|')) {
            if (p.isBlank()) continue
            val f = resolveSafe(root, p)
            if (f.canonicalPath == root.canonicalPath) continue
            try { deleteRec(f) } catch (_: Exception) {}
        }
        val rootKey = if (root.name == "0") "internal" else "sd"
        val r = newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "")
        r.addHeader("Location", "/?root=$rootKey")
        return r
    }

    private fun deleteRec(f: File) {
        if (f.isDirectory) f.listFiles()?.forEach { deleteRec(it) }
        f.delete()
    }

    // -------------------- RENAME --------------------
    private fun serveRename(root: File, q: Map<String, List<String>>): Response {
        if (!ServerPrefs.getAllowRename(ctx)) {
            return newFixedLengthResponse(
                Response.Status.FORBIDDEN, "text/plain", "Rename disabled"
            )
        }
        val relPath = q["path"]?.firstOrNull() ?: return redirectBack(root, "")
        val newName = q["newname"]?.firstOrNull() ?: return redirectBack(root, "")
        val src = resolveSafe(root, relPath)
        if (src.exists()) {
            val parent = src.parentFile ?: root
            val dst = File(parent, File(newName).name)
            try { src.renameTo(dst) } catch (_: Exception) {}
        }
        val rootKey = if (root.name == "0") "internal" else "sd"
        val r = newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "")
        r.addHeader("Location", "/?root=$rootKey")
        return r
    }

    // -------------------- ZIP --------------------
    private fun serveZip(root: File, q: Map<String, List<String>>): Response {
        if (!ServerPrefs.getAllowZip(ctx)) {
            return newFixedLengthResponse(
                Response.Status.FORBIDDEN, "text/plain", "Zip disabled"
            )
        }
        val paths = q["paths"]?.firstOrNull() ?: ""
        val items = paths.split('|').filter { it.isNotBlank() }
            .map { resolveSafe(root, it) }
            .filter { it.exists() }
        if (items.isEmpty()) return redirectBack(root, "")

        val zipName = "share_${System.currentTimeMillis()}.zip"
        val zipFile = File(ctx.cacheDir, zipName)
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                for (f in items) addToZip(zos, f, f.name)
            }
        } catch (_: Exception) {
            return newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR, "text/plain", "Zip error"
            )
        }
        val fis = FileInputStream(zipFile)
        val resp = newChunkedResponse(Response.Status.OK, "application/zip", fis)
        resp.addHeader(
            "Content-Disposition",
            "attachment; filename=\"$zipName\""
        )
        return resp
    }

    private fun addToZip(zos: ZipOutputStream, file: File, entryName: String) {
        if (file.isDirectory) {
            file.listFiles()?.forEach {
                addToZip(zos, it, "$entryName/${it.name}")
            }
        } else {
            zos.putNextEntry(ZipEntry(entryName))
            FileInputStream(file).use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }
}
