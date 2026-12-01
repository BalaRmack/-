package com.aipocket.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Файловые «корни», которые видит агент: папка проекта внутри приложения + папки телефона,
 * выбранные пользователем через SAF (без root), + распакованные архивы.
 *
 * Путь в инструментах — "метка/относительный/путь". Без метки — считается «проект».
 * Всё только через ContentResolver/DocumentsContract: никаких MANAGE_EXTERNAL_STORAGE.
 */
class Workspace(private val ctx: Context) {

    class Entry(val name: String, val isDir: Boolean, val size: Long)

    abstract class Root(val label: String, val writable: Boolean) {
        abstract fun list(rel: String): List<Entry>
        abstract fun read(rel: String, maxBytes: Int): String
        abstract fun exists(rel: String): Boolean
        abstract fun isDir(rel: String): Boolean
        abstract fun size(rel: String): Long
        abstract fun write(rel: String, text: String, append: Boolean): Boolean
        abstract fun mkdir(rel: String): Boolean
        abstract fun delete(rel: String): Boolean
        abstract fun move(from: String, to: String): Boolean

        /** Файл на диске (чтобы открыть в редакторе), если корень локальный. */
        open fun child(rel: String): File? = null
    }

    class FileRoot(label: String, private val base: File, canWrite: Boolean = true) : Root(label, canWrite) {

        private fun f(rel: String): File {
            val clean = normalizeRel(rel)
            val out = if (clean.isEmpty()) base else File(base, clean)
            val canon = out.canonicalPath
            val root = base.canonicalPath
            if (canon != root && !canon.startsWith(root + File.separator)) {
                throw IllegalArgumentException("Путь за пределами папки " + label)
            }
            return out
        }

        override fun list(rel: String) : List<Entry> {
            return try {
            (f(rel).listFiles() ?: emptyArray())
                .map { Entry(it.name, it.isDirectory, it.length()) }
                .sortedWith(compareByDescending<Entry> { it.isDir }.thenBy { it.name.lowercase(Locale.US) })
        } catch (e: Exception) {
            emptyList()
        }
        }

        override fun read(rel: String, maxBytes: Int) : String {
            return try {
            val file = f(rel)
            if (!file.exists() || file.isDirectory) ""
            else file.inputStream().use { readLimited(it, maxBytes).first }
        } catch (e: Exception) {
            ""
        }
        }

        override fun exists(rel: String) : Boolean {
            return try {
            f(rel).exists()
        } catch (e: Exception) {
            false
        }
        }

        override fun isDir(rel: String) : Boolean {
            return try {
            f(rel).isDirectory
        } catch (e: Exception) {
            false
        }
        }

        override fun size(rel: String) : Long {
            return try {
            f(rel).length()
        } catch (e: Exception) {
            0L
        }
        }

        override fun write(rel: String, text: String, append: Boolean) : Boolean {
            return try {
            if (!writable) return false
            val out = f(rel)
            out.parentFile?.mkdirs()
            if (append && out.exists()) out.appendText(text, Charsets.UTF_8) else out.writeText(text, Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
        }

        override fun mkdir(rel: String) : Boolean {
            return try {
            writable && f(rel).mkdirs()
        } catch (e: Exception) {
            false
        }
        }

        override fun delete(rel: String) : Boolean {
            return try {
            if (!writable) return false
            if (normalizeRel(rel).isEmpty()) return false
            val target = f(rel)
            if (target.isDirectory) target.deleteRecursively() else target.delete()
        } catch (e: Exception) {
            false
        }
        }

        override fun move(from: String, to: String) : Boolean {
            return try {
            if (!writable) return false
            val src = f(from)
            val dst = f(to)
            dst.parentFile?.mkdirs()
            src.renameTo(dst)
        } catch (e: Exception) {
            false
        }
        }

        override fun child(rel: String) : File? {
            return try {
            f(rel)
        } catch (e: Exception) {
            null
        }
        }
    }

    /** Корень поверх SAF-папки, выбранной через OpenDocumentTree. */
    class TreeRoot(private val ctx: Context, label: String, treeUri: Uri) : Root(label, true) {

        private val authority: String = treeUri.authority ?: "com.android.externalstorage.documents"
        private val treeDocId: String = DocumentsContract.getTreeDocumentId(treeUri)
        private val rootDoc: Uri = DocumentsContract.buildDocumentUri(authority, treeDocId)

        private fun childrenUri(docId: String): Uri = DocumentsContract.buildChildDocumentsUri(authority, docId)

        private fun docOf(docId: String): Uri =
            if (docId == treeDocId) rootDoc else DocumentsContract.buildDocumentUri(authority, docId)

        private fun mimeOf(name: String): String = when {
            name.endsWith(".kt") || name.endsWith(".kts") || name.endsWith(".java") || name.endsWith(".py") ||
                name.endsWith(".js") || name.endsWith(".ts") || name.endsWith(".sh") || name.endsWith(".md") ||
                name.endsWith(".css") || name.endsWith(".html") || name.endsWith(".gradle") ||
                name.endsWith(".xml") || name.endsWith(".txt") || name.endsWith(".json") ||
                name.endsWith(".toml") || name.endsWith(".yaml") || name.endsWith(".yml") ||
                name.endsWith(".properties") -> "text/plain"
            name.endsWith(".png") -> "image/png"
            name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
            name.endsWith(".zip") -> "application/zip"
            else -> "application/octet-stream"
        }

        /** (id родительской папки, имя листа) для относительного пути. */
        private fun split(rel: String): Pair<String, String> {
            val clean = normalizeRel(rel)
            if (clean.isEmpty()) return treeDocId to ""
            val name = clean.substringAfterLast('/')
            val parentRel = clean.substringBeforeLast('/', "")
            val parent = walk(parentRel) ?: throw IllegalArgumentException("Папка не найдена: " + parentRel)
            return DocumentsContract.getDocumentId(parent) to name
        }

        private fun walk(rel: String): Uri? {
            val clean = normalizeRel(rel)
            if (clean.isEmpty()) return rootDoc
            var docId = treeDocId
            for (part in clean.split('/')) {
                if (part.isEmpty()) continue
                val found = findChild(docId, part) ?: return null
                docId = DocumentsContract.getDocumentId(found)
            }
            return docOf(docId)
        }

        private fun findChild(parentDocId: String, name: String): Uri? {
            val c = ctx.contentResolver
            try {
                c.query(childrenUri(parentDocId), arrayOf(COL_ID, COL_NAME), null, null, null)?.use { cur ->
                    val idCol = cur.getColumnIndex(COL_ID)
                    val nameCol = cur.getColumnIndex(COL_NAME)
                    while (cur.moveToNext()) {
                        val n = if (nameCol >= 0) cur.getString(nameCol) else null
                        if (n == name) {
                            val id = if (idCol >= 0) cur.getString(idCol) else null
                            if (id == null) return null
                            return docOf(id)
                        }
                    }
                }
            } catch (e: Exception) {
                return null
            }
            return null
        }

        private fun entriesOf(parentDocId: String): List<Triple<String, String, Boolean>> {
            val out = ArrayList<Triple<String, String, Boolean>>()
            val c = ctx.contentResolver
            try {
                c.query(childrenUri(parentDocId), arrayOf(COL_ID, COL_NAME, COL_MIME), null, null, null)?.use { cur ->
                    val idCol = cur.getColumnIndex(COL_ID)
                    val nameCol = cur.getColumnIndex(COL_NAME)
                    val mimeCol = cur.getColumnIndex(COL_MIME)
                    while (cur.moveToNext()) {
                        val id = if (idCol >= 0) cur.getString(idCol) else null
                        if (id == null) continue
                        val name = if (nameCol >= 0) cur.getString(nameCol) else null
                        if (name == null) continue
                        val mime = if (mimeCol >= 0) cur.getString(mimeCol) else null
                        out.add(Triple(id, name, mime == DocumentsContract.Document.MIME_TYPE_DIR))
                    }
                }
            } catch (e: Exception) {
                /* нет доступа / протухший uri */
            }
            return out
        }

        override fun list(rel: String) : List<Entry> {
            return try {
            val pair = split(rel)
            entriesOf(pair.first).map { t ->
                val size = if (t.third) 0L else docSize(t.first)
                Entry(t.second, t.third, size)
            }.sortedWith(compareByDescending<Entry> { it.isDir }.thenBy { it.name.lowercase(Locale.US) })
        } catch (e: Exception) {
            emptyList()
        }
        }

        private fun readRaw(ctx: Context, uri: Uri): String = try {
            ctx.contentResolver.openInputStream(uri)?.use { readLimited(it, 2_000_000).first } ?: ""
        } catch (e: Exception) {
            ""
        }

        private fun docSize(docId: String): Long {
            val c = ctx.contentResolver
            try {
                c.query(docOf(docId), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) {
                        val col = cur.getColumnIndex(OpenableColumns.SIZE)
                        if (col >= 0 && !cur.isNull(col)) return cur.getLong(col)
                    }
                }
            } catch (e: Exception) {
                return 0L
            }
            return 0L
        }

        override fun read(rel: String, maxBytes: Int) : String {
            return try {
            val uri = walk(rel)
            if (uri == null) ""
            else ctx.contentResolver.openInputStream(uri)?.use { readLimited(it, maxBytes).first } ?: ""
        } catch (e: Exception) {
            ""
        }
        }

        override fun exists(rel: String) : Boolean {
            return try {
            normalizeRel(rel).isEmpty() || walk(rel) != null
        } catch (e: Exception) {
            false
        }
        }

        override fun isDir(rel: String) : Boolean {
            return try {
            if (normalizeRel(rel).isEmpty()) true
            else {
                val uri = walk(rel)
                if (uri == null) false
                else {
                    var dir = false
                    ctx.contentResolver.query(uri, arrayOf(COL_MIME), null, null, null)?.use { cur ->
                        if (cur.moveToFirst()) {
                            val col = cur.getColumnIndex(COL_MIME)
                            dir = col >= 0 && cur.getString(col) == DocumentsContract.Document.MIME_TYPE_DIR
                        }
                    }
                    dir
                }
            }
        } catch (e: Exception) {
            false
        }
        }

        override fun size(rel: String) : Long {
            return try {
            val uri = walk(rel)
            if (uri == null) 0L else docSize(DocumentsContract.getDocumentId(uri))
        } catch (e: Exception) {
            0L
        }
        }

        override fun write(rel: String, text: String, append: Boolean) : Boolean {
            return try {
            val pair = split(rel)
            val name = pair.second
            if (name.isEmpty()) return false
            var docId: String? = findChild(pair.first, name)?.let { DocumentsContract.getDocumentId(it) }
            if (docId == null) {
                val created = try {
                    DocumentsContract.createDocument(ctx.contentResolver, docOf(pair.first), mimeOf(name), name)
                } catch (e: Exception) {
                    null
                }
                if (created == null) return false
                docId = DocumentsContract.getDocumentId(created)
            }
            val id = docId ?: return false
            val payload = if (append) (readRaw(ctx, docOf(id)) + text) else text
            val out = ctx.contentResolver.openOutputStream(docOf(id), "wt") ?: return false
            out.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            true
        } catch (e: Exception) {
            false
        }
        }

        override fun mkdir(rel: String) : Boolean {
            return try {
            val clean = normalizeRel(rel)
            if (clean.isEmpty()) return true
            var docId = treeDocId
            for (part in clean.split('/')) {
                if (part.isEmpty()) continue
                val existing = findChild(docId, part)
                if (existing != null) {
                    docId = DocumentsContract.getDocumentId(existing)
                } else {
                    val created = try {
                        DocumentsContract.createDocument(
                            ctx.contentResolver, docOf(docId), DocumentsContract.Document.MIME_TYPE_DIR, part
                        )
                    } catch (e: Exception) {
                        null
                    }
                    if (created == null) return false
                    docId = DocumentsContract.getDocumentId(created)
                }
            }
            true
        } catch (e: Exception) {
            false
        }
        }

        override fun delete(rel: String) : Boolean {
            return try {
            if (normalizeRel(rel).isEmpty()) return false
            val uri = walk(rel) ?: return false
            DocumentsContract.deleteDocument(ctx.contentResolver, uri)
        } catch (e: Exception) {
            false
        }
        }

        override fun move(from: String, to: String) : Boolean {
            return try {
            val srcUri = walk(from) ?: return false
            val newName = normalizeRel(to).substringAfterLast('/')
            if (newName.isEmpty()) false
            else DocumentsContract.renameDocument(ctx.contentResolver, srcUri, newName) != null
        } catch (e: Exception) {
            false
        }
        }
    }

    companion object {

        const val PROJECT = "проект"
        const val ZIP_PREFIX = "zip-"
        const val MAX_UNZIP_BYTES = 80_000_000L

        // не const: это Java-константы времени выполнения, Kotlin их в const не принимает
        private val COL_ID = DocumentsContract.Document.COLUMN_DOCUMENT_ID
        private val COL_NAME = DocumentsContract.Document.COLUMN_DISPLAY_NAME
        private val COL_MIME = DocumentsContract.Document.COLUMN_MIME_TYPE

        fun normalizeRel(rel: String): String {
            val parts = ArrayList<String>()
            for (p in rel.trim().replace('\\', '/').trimStart('/').split('/')) {
                if (p.isEmpty() || p == ".") continue
                if (p == "..") {
                    if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    continue
                }
                parts.add(p)
            }
            return parts.joinToString("/")
        }

        fun readLimited(input: InputStream, maxBytes: Int): Pair<String, Boolean> {
            val limit = maxBytes.coerceIn(1, 4_000_000)
            val bytes = ByteArray(limit + 1)
            var total = 0
            while (total < bytes.size) {
                val n = try {
                    input.read(bytes, total, bytes.size - total)
                } catch (e: Exception) {
                    break
                }
                if (n <= 0) break
                total += n
            }
            val cut = minOf(total, limit)
            var text = String(bytes, 0, cut, Charsets.UTF_8)
            if (text.indexOf(0.toChar()) >= 0) {
                // бинарник: оставляем только читабельные куски
                text = text.lines().joinToString("\n") { line ->
                    val sb = StringBuilder()
                    for (ch in line) {
                        val code = ch.code
                        if (code == 0) break
                        if (code >= 9 && code < 32 && code != 10 && code != 13) continue
                        sb.append(ch)
                    }
                    sb.toString()
                }
            }
            return text to (total > limit)
        }
    }

    // ---------------- корни ----------------

    fun projectDir(): File = File(ctx.filesDir, "code").apply { if (!exists()) mkdirs() }

    fun zipsDir(): File = File(ctx.filesDir, "zips").apply { if (!exists()) mkdirs() }

    private fun safRoots(): List<Root> {
        val out = ArrayList<Root>()
        for (t in Settings.trees(ctx)) {
            try {
                out.add(TreeRoot(ctx, t.label, Uri.parse(t.uri)))
            } catch (e: Exception) {
                /* протухший uri — молча пропускаем */
            }
        }
        return out
    }

    fun zipRoots(): List<Root> {
        val dir = zipsDir()
        val kids = dir.listFiles { f: File -> f.isDirectory } ?: return emptyList()
        return kids.sortedBy { it.name }.map { FileRoot(ZIP_PREFIX + it.name, it, false) }
    }

    fun roots(): List<Root> {
        val list = ArrayList<Root>()
        list.add(FileRoot(PROJECT, projectDir(), true))
        list.add(FileRoot("вложения", File(ctx.filesDir, "attachments"), false))
        list.addAll(safRoots())
        list.addAll(zipRoots())
        return list
    }

    fun find(label: String): Root? {
        val clean = label.trim().trimEnd('/')
        if (clean.isEmpty()) return roots().firstOrNull()
        val exact = roots().firstOrNull { it.label.equals(clean, ignoreCase = true) }
        if (exact != null) return exact
        val stripped = clean.removePrefix(ZIP_PREFIX)
        return roots().firstOrNull { it.label.equals(stripped, ignoreCase = true) }
    }

    /** Разбивает "метка/отн/путь" на корень + относительный путь. */
    fun resolve(path: String): Pair<Root, String> {
        val raw = path.trim().replace('\\', '/').trimStart('/')
        if (raw.isEmpty()) {
            val first = roots().firstOrNull() ?: throw IllegalArgumentException("Нет доступных папок")
            return first to ""
        }
        val head = raw.substringBefore('/', "")
        val rest = if (raw.contains('/')) raw.substringAfter('/') else ""
        val labelled = find(head)
        if (labelled != null && raw.contains('/')) return labelled to normalizeRel(rest)
        if (labelled != null && !raw.contains('/')) {
            // просто "проект" — это корень
            return labelled to ""
        }
        val def = find(Settings.agentRoot(ctx)) ?: find(PROJECT)
            ?: throw IllegalArgumentException("Нет доступных папок")
        return def to normalizeRel(raw)
    }

    fun display(path: String): String {
        val pair = try {
            resolve(path)
        } catch (e: Exception) {
            return path
        }
        return if (pair.second.isEmpty()) pair.first.label + "/" else pair.first.label + "/" + pair.second
    }

    fun rootsBrief(): String {
        val sb = StringBuilder()
        for (r in roots()) {
            val n = try {
                r.list("").size
            } catch (e: Exception) {
                0
            }
            sb.append("· ").append(r.label).append("/ — ")
                .append(if (r.writable) "запись разрешена" else "только чтение")
                .append(", элементов в корне: ").append(n).append('\n')
        }
        val defaultRoot = Settings.agentRoot(ctx).ifBlank { PROJECT }
        sb.append("по умолчанию путь без метки = ").append(defaultRoot).append("/").append('\n')
        val trees = Settings.trees(ctx)
        if (trees.isEmpty()) {
            sb.append("(доступа к папкам телефона ещё нет — пользователь может выдать его в ⚙ → «Папки для агента»)")
        }
        return sb.toString().trimEnd()
    }

    // ---------------- архивы ----------------

    /** Распаковывает zip в filesDir/zips/<имя>/; возвращает число файлов. */
    fun unzipTo(name: String, src: File): Pair<File, Int> {
        val base = sanitize(name.removeSuffix(".zip").removeSuffix(".ZIP"))
        val dest = File(zipsDir(), base)
        try {
            if (dest.exists()) dest.deleteRecursively()
        } catch (e: Exception) {
            /* ignore */
        }
        val count = src.inputStream().use { unzip(it, dest, MAX_UNZIP_BYTES) }
        return dest to count
    }

    fun unzip(stream: InputStream, destDir: File, limitBytes: Long): Int {
        if (!destDir.exists()) destDir.mkdirs()
        var count = 0
        var written = 0L
        var overflow = false
        ZipInputStream(stream.buffered()).use { zin ->
            while (!overflow) {
                val entry: ZipEntry = zin.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    val safe = normalizeRel(entry.name)
                    if (safe.isBlank()) continue
                    val out = File(destDir, safe)
                    if (!out.canonicalPath.startsWith(destDir.canonicalPath + File.separator)) continue
                    out.parentFile?.mkdirs()
                    out.outputStream().use { os ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = zin.read(buf)
                            if (n <= 0) break
                            written += n
                            if (written > limitBytes) {
                                overflow = true
                                break
                            }
                            os.write(buf, 0, n)
                        }
                    }
                    count++
                } catch (e: Exception) {
                    /* битая запись — пропускаем */
                } finally {
                    try {
                        zin.closeEntry()
                    } catch (e: Exception) {
                        /* ignore */
                    }
                }
            }
        }
        return count
    }

    fun zipDir(srcDir: File, destZip: File): Int {
        var n = 0
        destZip.parentFile?.mkdirs()
        ZipOutputStream(destZip.outputStream().buffered()).use { zout ->
            val stack = ArrayList<Pair<File, String>>()
            stack.add(srcDir to "")
            while (stack.isNotEmpty()) {
                val top = stack.removeAt(stack.size - 1)
                val kids = top.first.listFiles() ?: continue
                for (k in kids) {
                    val rel = if (top.second.isEmpty()) k.name else top.second + "/" + k.name
                    if (k.isDirectory) {
                        stack.add(k to rel)
                    } else {
                        if (k.length() > 40_000_000L) continue
                        zout.putNextEntry(ZipEntry(rel))
                        k.inputStream().use { it.copyTo(zout) }
                        zout.closeEntry()
                        n++
                    }
                }
            }
        }
        return n
    }

    /** Плоский обход дерева: список "путь|размер" для текстовых файлов. */
    fun walkFiles(root: Root, rel: String, maxFiles: Int, accept: (String) -> Boolean): List<String> {
        val out = ArrayList<String>()
        val stack = ArrayList<String>()
        stack.add(rel)
        var guard = 0
        while (stack.isNotEmpty() && out.size < maxFiles && guard < 20000) {
            guard++
            val cur = stack.removeAt(stack.size - 1)
            val entries = try {
                root.list(cur)
            } catch (e: Exception) {
                emptyList()
            }
            for (e in entries) {
                val path = if (cur.isEmpty()) e.name else cur + "/" + e.name
                if (e.isDir) {
                    if (skipDir(e.name)) continue
                    if (stack.size < 500) stack.add(path)
                } else if (accept(path)) {
                    out.add(path + "|" + e.size)
                    if (out.size >= maxFiles) break
                }
            }
        }
        return out
    }

    fun treeListing(root: Root, rel: String, depth: Int, max: Int): Pair<List<String>, Int> {
        val out = ArrayList<String>()
        var total = 0
        fun walk(r: String, indent: String, level: Int) {
            if (out.size >= max || total > 6000) return
            val entries = try {
                root.list(r)
            } catch (e: Exception) {
                emptyList()
            }
            for (e in entries) {
                if (out.size >= max) return
                total++
                val path = if (r.isEmpty()) e.name else r + "/" + e.name
                val tail = if (e.isDir) "/" else " (" + e.size + ")"
                out.add(indent + e.name + tail)
                if (e.isDir && level < depth && !skipDir(e.name)) walk(path, indent + "  ", level + 1)
            }
        }
        walk(rel, "", 0)
        return out to total
    }

    private fun skipDir(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower == ".git" || lower == "node_modules" || lower == "build" || lower == "dist" ||
            lower == "__pycache__" || lower == ".gradle" || lower == ".idea" || lower == "venv" ||
            lower == ".venv" || lower == "target" || lower == "unpacked-libs" || lower == "vendor" ||
            lower == ".next" || lower == "obj" || lower == "bin"
    }

    private fun sanitize(name: String): String {
        val sb = StringBuilder()
        for (ch in name) {
            if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') sb.append(ch)
            else if (sb.isNotEmpty() && sb.last() != '-') sb.append('-')
        }
        val out = sb.toString().trim('-')
        return out.ifBlank { "archive" }.take(48)
    }
}
