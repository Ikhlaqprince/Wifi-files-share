package com.wififilemanager

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Environment
import fi.iki.elonen.NanoHTTPD
import java.io.*
import java.net.URLEncoder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WiFiFileServer(private val ctx: Context, port: Int) : NanoHTTPD(port) {

    private fun rootPath(query: Map<String, List<String>>): File {
        return when (query["root"]?.firstOrNull() ?: "internal") {
            "sd" -> {
                val sd = System.getenv("EXTERNAL_STORAGE2") ?: "/storage/sdcard1"
                val f = File(sd)
                if (f.exists() && f.isDirectory) f else Environment.getExternalStorageDirectory()
            }
            else -> Environment.getExternalStorageDirectory()
        }.canonicalFile
    }

    private fun resolveSafe(root: File, rel: String): File {
        val base = root.canonicalFile
        val candidate = File(base, rel.trimStart('/')).canonicalFile
        val basePath = base.path.trimEnd(File.separatorChar)
        if (candidate.path != basePath && !candidate.path.startsWith(basePath + File.separator)) {
            throw SecurityException("Invalid path")
        }
        return candidate
    }

    override fun serve(session: IHTTPSession): Response {
        return try {
            // NanoHTTPD does not populate POST parameters until parseBody() is called.
            // Parse exactly once, before reading session.parameters.
            val bodyFiles = HashMap<String, String>()
            if (session.method == Method.POST || session.method == Method.PUT) {
                session.parseBody(bodyFiles)
            }
            val q = session.parameters
            val uri = session.uri
            val root = rootPath(q)
            val rel = q["path"]?.firstOrNull() ?: ""
            when {
                uri == "/" || uri == "/index.html" || uri == "/list" -> serveIndex(root, rel)
                uri == "/download" && session.method == Method.GET -> serveDownload(root, rel)
                uri == "/upload" && session.method == Method.POST -> serveUpload(root, rel, q, bodyFiles)
                uri == "/delete" && session.method == Method.POST -> serveDelete(root, q)
                uri == "/rename" && session.method == Method.POST -> serveRename(root, q)
                uri == "/zip" && session.method == Method.POST -> serveZip(root, q)
                uri in listOf("/upload", "/delete", "/rename", "/zip") ->
                    newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "POST required")
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found")
            }
        } catch (e: SecurityException) {
            newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Invalid path")
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Error: ${e.message ?: "Request failed"}")
        }
    }

    private fun batteryPercent(): String {
        return try {
            val intent = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) "${(level * 100 / scale)}%" else "N/A"
        } catch (_: Exception) { "N/A" }
    }

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun url(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun rootKey(root: File): String = if (root.canonicalPath == Environment.getExternalStorageDirectory().canonicalPath) "internal" else "sd"

    private fun redirectBack(root: File, rel: String): Response {
        val response = newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "")
        response.addHeader("Location", "/?root=${rootKey(root)}&path=${url(rel)}")
        return response
    }

    private fun serveIndex(root: File, rel: String): Response {
        val current = resolveSafe(root, rel)
        if (!current.exists() || !current.isDirectory) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Folder not found")
        val deviceName = esc(ServerPrefs.getDeviceName(ctx))
        val battery = batteryPercent()
        val allowUp = ServerPrefs.getAllowUpload(ctx)
        val allowDel = ServerPrefs.getAllowDelete(ctx)
        val allowRen = ServerPrefs.getAllowRename(ctx)
        val allowZip = ServerPrefs.getAllowZip(ctx)
        val parentRel = if (current.canonicalPath == root.canonicalPath) null else
            current.parentFile?.canonicalPath?.removePrefix(root.canonicalPath)?.trimStart('/')
        val rootId = rootKey(root)
        val entries = (current.listFiles() ?: emptyArray()).sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))
        val sb = StringBuilder()
        sb.append("""<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>$deviceName • WiFi File Manager</title>
<style>
*{box-sizing:border-box}body{font-family:Roboto,Arial,sans-serif;margin:0;background:#0b1220;color:#e2e8f0}header{padding:14px 16px;background:#14233d;border-bottom:1px solid #29415f;display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap}h1{font-size:17px;margin:0}.sub{font-size:12px;color:#a9bdd7;margin-top:4px}.tabs a{color:#7dd3fc;text-decoration:none;margin-left:10px}.wrap{padding:14px;max-width:1200px;margin:auto}.card{background:#14233d;border:1px solid #29415f;border-radius:12px;padding:13px;margin-bottom:14px}h2{font-size:14px;color:#9fb4cf;margin:0 0 10px}.crumbs{font-size:12px;color:#9fb4cf;word-break:break-all;margin:8px 0 12px}.crumbs a,a{color:#7dd3fc;text-decoration:none}table{width:100%;border-collapse:collapse}th,td{padding:9px 6px;border-bottom:1px solid #29415f;text-align:left;font-size:13px;vertical-align:middle}th{font-size:11px;color:#9fb4cf;text-transform:uppercase}.name{overflow-wrap:anywhere}.actions{display:flex;flex-wrap:wrap;gap:5px}.btn{border:0;border-radius:6px;padding:6px 8px;font-size:11px;font-weight:600;background:#38bdf8;color:#082033;cursor:pointer}.btn.gray{background:#334b68;color:#e6f1ff}.btn.red{background:#dc5555;color:white}.btn:disabled{opacity:.45}.upload{display:flex;flex-direction:column;gap:8px}input[type=file]{width:100%;color:#cbd5e1;font-size:12px}.muted{color:#9fb4cf;font-size:12px}.empty{text-align:center;padding:22px;color:#94a3b8}@media(max-width:620px){th:nth-child(2),td:nth-child(2){display:none}td,th{padding:7px 4px}.btn{padding:6px;font-size:10px}}
</style></head><body>""")
        sb.append("<header><div><h1>📶 $deviceName</h1><div class='sub'>WiFi File Manager · Battery: $battery</div></div><div class='tabs'><a href='/?root=internal'>Internal</a><a href='/?root=sd'>SD Card</a></div></header>")
        sb.append("<main class='wrap'><section class='card'><h2>📂 FILE MANAGER</h2><div class='crumbs'><a href='/?root=$rootId'>/</a>")
        var acc = ""
        for (seg in rel.trim('/').split('/').filter { it.isNotBlank() }) {
            acc = if (acc.isEmpty()) seg else "$acc/$seg"
            sb.append(" / <a href='/?root=$rootId&path=${url(acc)}'>${esc(seg)}</a>")
        }
        sb.append("</div><table><thead><tr><th>Name</th><th>Size</th><th>Actions</th></tr></thead><tbody>")
        if (parentRel != null) sb.append("<tr><td colspan='3'>📁 <a href='/?root=$rootId&path=${url(parentRel)}'>.. (parent folder)</a></td></tr>")
        if (entries.isEmpty()) sb.append("<tr><td colspan='3' class='empty'>This folder is empty</td></tr>")
        for (f in entries) {
            val childRel = if (rel.isBlank()) f.name else "$rel/${f.name}"
            val safeRel = esc(childRel)
            val displayName = esc(f.name) + if (f.isDirectory) "/" else ""
            val icon = if (f.isDirectory) "📁" else fileIcon(f.name)
            val size = if (f.isDirectory) "Folder" else humanSize(f.length())
            sb.append("<tr data-path='$safeRel'><td class='name'>$icon ")
            if (f.isDirectory) sb.append("<a href='/?root=$rootId&path=${url(childRel)}'>$displayName</a>") else sb.append(displayName)
            sb.append("</td><td>$size</td><td><div class='actions'>")
            if (!f.isDirectory) sb.append("<a class='btn gray' href='/download?root=$rootId&path=${url(childRel)}'>Download</a>")
            if (allowRen) sb.append("<button class='btn gray' onclick='renameItem(this)'>Rename</button>")
            if (allowDel) sb.append("<button class='btn red' onclick='deleteItem(this)'>Delete</button>")
            if (allowZip) sb.append("<button class='btn' onclick='zipItem(this)'>ZIP</button>")
            sb.append("</div></td></tr>")
        }
        sb.append("</tbody></table></section>")
        sb.append("<section class='card'><h2>⬆ MULTI-FILE UPLOAD</h2>")
        if (allowUp) sb.append("<form id='uploadForm' class='upload' onsubmit='uploadFiles(event)'><input id='files' type='file' multiple required><button class='btn' type='submit'>Upload selected files</button><div id='uploadStatus' class='muted'>You can select multiple files at once.</div></form>")
        else sb.append("<div class='muted'>Upload is disabled by the host.</div>")
        sb.append("</section><div class='muted'>Host: $deviceName · Battery: $battery · Server port: 8080</div></main>")
        sb.append("""<script>
const ROOT='$rootId', FOLDER='${url(rel)}';
function rowPath(b){return b.closest('tr').dataset.path}
async function post(url,data){const body=new URLSearchParams(data);return fetch(url,{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded;charset=UTF-8'},body})}
async function renameItem(b){const p=rowPath(b),old=p.split('/').pop(),n=prompt('Enter the new name:',old);if(!n||n.trim()===old)return;const r=await post('/rename',{root:ROOT,path:p,newname:n.trim()});if(!r.ok)alert('Rename failed: '+await r.text());location.reload()}
async function deleteItem(b){const p=rowPath(b);if(!confirm('Delete '+p+'?'))return;const r=await post('/delete',{root:ROOT,path:p,returnPath:FOLDER});if(!r.ok)alert('Delete failed: '+await r.text());location.reload()}
async function zipItem(b){const p=rowPath(b);b.disabled=true;try{const r=await post('/zip',{root:ROOT,path:p});if(!r.ok)throw new Error(await r.text());const blob=await r.blob(),a=document.createElement('a'),u=URL.createObjectURL(blob);a.href=u;a.download=p.split('/').pop()+'.zip';document.body.appendChild(a);a.click();a.remove();URL.revokeObjectURL(u)}catch(e){alert('ZIP failed: '+e.message)}finally{b.disabled=false}}
async function uploadFiles(e){e.preventDefault();const input=document.getElementById('files'),status=document.getElementById('uploadStatus'),files=Array.from(input.files);if(!files.length)return;status.textContent='Uploading 0/'+files.length+'...';for(let i=0;i<files.length;i++){const fd=new FormData();fd.append('file',files[i],files[i].name);try{const r=await fetch('/upload?root='+ROOT+'&path='+FOLDER,{method:'POST',body:fd});if(!r.ok)throw new Error(await r.text());status.textContent='Uploaded '+(i+1)+'/'+files.length}else{status.textContent='Upload failed: '+files[i].name;return}}status.textContent='All '+files.length+' files uploaded.';setTimeout(()=>location.reload(),700)}
</script></body></html>""")
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", sb.toString())
    }

    private fun fileIcon(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp" -> "🖼"
        "mp4", "mkv", "mov", "avi" -> "🎬"
        "mp3", "wav", "flac", "ogg" -> "🎵"
        "pdf" -> "📕"
        "zip", "rar", "7z", "tar", "gz" -> "📦"
        "apk" -> "🤖"
        "txt", "log", "md" -> "📄"
        "doc", "docx" -> "📝"
        "xls", "xlsx" -> "📊"
        "ppt", "pptx" -> "📽"
        else -> "📄"
    }

    private fun humanSize(bytes: Long): String {
        var value = bytes.toDouble(); val units = arrayOf("B", "KB", "MB", "GB", "TB"); var i = 0
        while (value >= 1024 && i < units.size - 1) { value /= 1024; i++ }
        return String.format(Locale.US, "%.1f %s", value, units[i])
    }

    private fun serveDownload(root: File, rel: String): Response {
        val target = resolveSafe(root, rel)
        if (!target.exists() || target.isDirectory) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "File not found")
        val response = newChunkedResponse(Response.Status.OK, mimeFor(target.name), FileInputStream(target))
        response.addHeader("Content-Disposition", "attachment; filename=\"${target.name.replace("\"", "_").replace("\r", "").replace("\n", "")}\"")
        return response
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"; "pdf" -> "application/pdf"
        "mp4" -> "video/mp4"; "mp3" -> "audio/mpeg"; "txt" -> "text/plain"; "html" -> "text/html"; "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    private fun uniqueFile(folder: File, original: String): File {
        val clean = File(original).name.ifBlank { "upload.bin" }
        var target = File(folder, clean); if (!target.exists()) return target
        val base = clean.substringBeforeLast('.', clean); val ext = clean.substringAfterLast('.', "").let { if (it.isEmpty() || it == clean) "" else ".$it" }
        var n = 1; while (target.exists()) { target = File(folder, "$base ($n)$ext"); n++ }
        return target
    }

    private fun serveUpload(root: File, rel: String, q: Map<String, List<String>>, bodyFiles: Map<String, String>): Response {
        if (!ServerPrefs.getAllowUpload(ctx)) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Upload disabled")
        val folder = resolveSafe(root, rel)
        if (!folder.exists() && !folder.mkdirs()) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Cannot create upload folder")
        if (!folder.isDirectory) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Upload target is not a folder")
        val uploadEntries = bodyFiles.entries.filter { it.key == "file" || it.key.startsWith("file-") || it.key.startsWith("file[") }
        if (uploadEntries.isEmpty()) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "No uploaded file received")
        var count = 0
        for ((key, tempPath) in uploadEntries) {
            val original = q[key]?.firstOrNull() ?: q["file"]?.firstOrNull() ?: "upload_${System.currentTimeMillis()}_${count}.bin"
            val target = uniqueFile(folder, original)
            try { File(tempPath).inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }; count++ }
            catch (e: Exception) { return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Upload failed: ${e.message}") }
        }
        return newFixedLengthResponse(Response.Status.OK, "text/plain", "Uploaded $count file(s)")
    }

    private fun serveDelete(root: File, q: Map<String, List<String>>): Response {
        if (!ServerPrefs.getAllowDelete(ctx)) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Delete disabled")
        val paths = (q["path"]?.firstOrNull()?.let { listOf(it) } ?: q["paths"]?.firstOrNull().orEmpty().split('|')).filter { it.isNotBlank() }
        if (paths.isEmpty()) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "No path supplied")
        for (path in paths) {
            val target = resolveSafe(root, path)
            if (target.canonicalPath == root.canonicalPath) continue
            if (target.exists() && !deleteRec(target)) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Could not delete ${target.name}")
        }
        val back = q["returnPath"]?.firstOrNull() ?: ""
        return redirectBack(root, back)
    }

    private fun deleteRec(file: File): Boolean {
        if (file.isDirectory) for (child in file.listFiles() ?: emptyArray()) if (!deleteRec(child)) return false
        return !file.exists() || file.delete()
    }

    private fun serveRename(root: File, q: Map<String, List<String>>): Response {
        if (!ServerPrefs.getAllowRename(ctx)) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Rename disabled")
        val rel = q["path"]?.firstOrNull() ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Missing path")
        val newName = q["newname"]?.firstOrNull()?.trim().orEmpty()
        if (newName.isBlank() || newName in listOf(".", "..") || newName.contains('/') || newName.contains('\\')) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Invalid new name")
        val source = resolveSafe(root, rel)
        if (!source.exists() || source.canonicalPath == root.canonicalPath) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Source not found")
        val parent = source.parentFile ?: root
        val destination = File(parent, newName)
        if (destination.exists()) return newFixedLengthResponse(Response.Status.CONFLICT, "text/plain", "A file with that name already exists")
        if (!source.renameTo(destination)) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Rename failed")
        return redirectBack(root, parent.canonicalPath.removePrefix(root.canonicalPath).trimStart('/'))
    }

    private fun serveZip(root: File, q: Map<String, List<String>>): Response {
        if (!ServerPrefs.getAllowZip(ctx)) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "ZIP disabled")
        val requested = (q["path"]?.firstOrNull()?.let { listOf(it) } ?: q["paths"]?.firstOrNull().orEmpty().split('|')).filter { it.isNotBlank() }
        if (requested.isEmpty()) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "No item selected")
        val items = requested.map { resolveSafe(root, it) }.filter { it.exists() && it.canonicalPath != root.canonicalPath }
        if (items.isEmpty()) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Items not found")
        val zipName = "wifi_share_${System.currentTimeMillis()}.zip"
        val zipFile = File(ctx.cacheDir, zipName)
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                val used = HashSet<String>()
                for (item in items) addToZip(zos, item, item.name, used)
            }
        } catch (e: Exception) {
            zipFile.delete()
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "ZIP error: ${e.message}")
        }
        val response = newChunkedResponse(Response.Status.OK, "application/zip", FileInputStream(zipFile))
        response.addHeader("Content-Disposition", "attachment; filename=\"$zipName\"")
        return response
    }

    private fun addToZip(zos: ZipOutputStream, file: File, entryName: String, used: MutableSet<String>) {
        val normalized = entryName.replace('\\', '/').trimStart('/')
        if (file.isDirectory) {
            val dirName = if (normalized.endsWith('/')) normalized else "$normalized/"
            if (used.add(dirName)) { zos.putNextEntry(ZipEntry(dirName)); zos.closeEntry() }
            val children = file.listFiles() ?: emptyArray()
            for (child in children.sortedBy { it.name.lowercase(Locale.ROOT) }) addToZip(zos, child, "$normalized/${child.name}", used)
        } else if (used.add(normalized)) {
            zos.putNextEntry(ZipEntry(normalized))
            FileInputStream(file).use { input -> input.copyTo(zos) }
            zos.closeEntry()
        }
    }
}
