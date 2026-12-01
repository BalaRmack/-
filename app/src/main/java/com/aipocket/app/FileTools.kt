package com.aipocket.app

import android.content.Context
import android.os.Build
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Инструменты агента: файлы (локальные и SAF), архивы, поиск по проекту, веб.
 * Каждый инструмент возвращает короткий текстовый отчёт — его читает модель.
 */
object FileTools {

    private const val MAX_READ = 60_000
    private const val MAX_GREP_FILES = 500

    // ---------------- схемы для API ----------------

    private fun fn(name: String, desc: String, props: JSONObject, vararg required: String): JSONObject {
        val params = JSONObject()
        params.put("type", "object")
        params.put("properties", props)
        if (required.isNotEmpty()) {
            val arr = JSONArray()
            required.forEach { arr.put(it) }
            params.put("required", arr)
        }
        val f = JSONObject()
        f.put("name", name)
        f.put("description", desc)
        f.put("parameters", params)
        val tool = JSONObject()
        tool.put("type", "function")
        tool.put("function", f)
        return tool
    }

    private fun p(name: String, type: String, desc: String): JSONObject {
        val o = JSONObject()
        o.put("type", type)
        o.put("description", desc)
        return o
    }

    fun definitions(): JSONArray {
        val list = JSONArray()
        list.put(
            fn(
                "list_files", "Показать содержимое папки (дерево). Путь без метки = папка проекта.",
                JSONObject()
                    .put("path", p("path", "string", "папка, например проект или Загрузки/docs"))
                    .put("depth", p("depth", "integer", "глубина вложенности, 1..4, по умолчанию 2"))
                    .put("max_items", p("max_items", "integer", "максимум строк, по умолчанию 150")),
                "path"
            )
        )
        list.put(
            fn(
                "read_file", "Прочитать текстовый файл целиком или куском (по строкам).",
                JSONObject()
                    .put("path", p("path", "string", "путь к файлу"))
                    .put("start_line", p("start_line", "integer", "первая строка, начиная с 1"))
                    .put("lines", p("lines", "integer", "сколько строк прочитать, по умолчанию 250, максимум 700"))
            )
        )
        list.put(
            fn(
                "write_file",
                "Создать или полностью перезаписать файл. Передавай ПОЛНОЕ содержимое, без многоточий.",
                JSONObject()
                    .put("path", p("path", "string", "путь к файлу"))
                    .put("content", p("content", "string", "содержимое файла"))
                    .put("append", p("append", "boolean", "true — дописать в конец вместо перезаписи"))
            )
        )
        list.put(
            fn(
                "edit_file", "Точечная замена в файле: найти текст и заменить его. Быстрее и безопаснее, чем переписать файл.",
                JSONObject()
                    .put("path", p("path", "string", "путь к файлу"))
                    .put("find", p("find", "string", "точный фрагмент, который надо найти"))
                    .put("replace", p("replace", "string", "на что заменить"))
                    .put("all", p("all", "boolean", "заменить все вхождения (по умолчанию только первое)"))
            )
        )
        list.put(
            fn(
                "make_dir", "Создать папку (вместе с промежуточными).",
                JSONObject().put("path", p("path", "string", "путь к папке")), "path"
            )
        )
        list.put(
            fn(
                "delete_path", "Удалить файл или папку со всем содержимым.",
                JSONObject().put("path", p("path", "string", "что удалить")), "path"
            )
        )
        list.put(
            fn(
                "move_path", "Переместить/переименовать файл или папку.",
                JSONObject()
                    .put("from", p("from", "string", "откуда"))
                    .put("to", p("to", "string", "куда (в пределах одного корня)")),
                "from", "to"
            )
        )
        list.put(
            fn(
                "find_files", "Найти файлы по подстроке в пути (и, опционально, по расширению).",
                JSONObject()
                    .put("path", p("path", "string", "где искать (папка), пусто — во всех доступных корнях"))
                    .put("query", p("query", "string", "что искать в имени/пути"))
                    .put("ext", p("ext", "string", "расширение без точки, например kt"))
                    .put("limit", p("limit", "integer", "максимум результатов, по умолчанию 60"))
            )
        )
        list.put(
            fn(
                "grep", "Искать подстроку в содержимом файлов. Возвращает файл:строка и саму строку.",
                JSONObject()
                    .put("path", p("path", "string", "файл или папка для поиска"))
                    .put("query", p("query", "string", "что искать"))
                    .put("ignore_case", p("ignore_case", "boolean", "игнорировать регистр, по умолчанию true"))
                    .put("max_matches", p("max_matches", "integer", "максимум совпадений, по умолчанию 40"))
            )
        )
        list.put(
            fn(
                "scaffold_project",
                "Создать скелет нового проекта готовым шаблоном: android-app, web-app, python-cli, node-app.",
                JSONObject()
                    .put("kind", p("kind", "string", "тип проекта"))
                    .put("name", p("name", "string", "имя проекта (латиницей, станет именем папки)"))
            )
        )
        list.put(
            fn(
                "pack_zip", "Упаковать папку в zip-архив (внутри папки проекта).",
                JSONObject()
                    .put("source", p("source", "string", "папка, например проект/myapp"))
                    .put("out", p("out", "string", "куда положить архив, например проект/myapp.zip")),
                "source"
            )
        )
        list.put(
            fn(
                "unpack_zip", "Распаковать zip-архив, доступный агенту (например прикреплённый пользователем).",
                JSONObject().put("path", p("path", "string", "путь к .zip")), "path"
            )
        )
        list.put(
            fn(
                "web_search", "Поиск в интернете: версии библиотек, документация, свежие факты.",
                JSONObject()
                    .put("query", p("query", "string", "поисковый запрос"))
                    .put("count", p("count", "integer", "число результатов, 1..10, по умолчанию 6"))
            )
        )
        list.put(
            fn(
                "web_fetch", "Загрузить страницу и вернуть её текст (markdown).",
                JSONObject()
                    .put("url", p("url", "string", "https://…"))
                    .put("max_chars", p("max_chars", "integer", "объём текста, по умолчанию 12000"))
            )
        )
        list.put(
            fn(
                "device_info", "Справка об устройстве и о том, какие папки доступны агенту.",
                JSONObject()
            )
        )
        return list
    }

    // ---------------- вызов ----------------

    class Ctx(
        val ctx: Context,
        val ws: Workspace,
        val allowWrite: Boolean
    )

    fun run(c: Ctx, call: Api.ToolCall, rootsHint: String): String {
        val args = argsOf(call)
        return try {
            when (call.name.trim().removePrefix("function.")) {
                "list_files" -> listFiles(c, args)
                "read_file" -> readFile(c, args)
                "write_file" -> writeFile(c, args)
                "edit_file" -> editFile(c, args)
                "make_dir" -> makeDir(c, args)
                "delete_path" -> deletePath(c, args)
                "move_path" -> movePath(c, args)
                "find_files" -> findFiles(c, args)
                "grep" -> grep(c, args)
                "scaffold_project" -> scaffold(c, args)
                "pack_zip" -> packZip(c, args)
                "unpack_zip" -> unpackZip(c, args)
                "web_search" -> webSearch(args)
                "web_fetch" -> webFetch(args)
                "device_info" -> deviceInfo(c, rootsHint)
                else -> "ошибка: неизвестный инструмент «${call.name}». Доступны: list_files, read_file, write_file, " +
                    "edit_file, make_dir, delete_path, move_path, find_files, grep, scaffold_project, pack_zip, " +
                    "unpack_zip, web_search, web_fetch, device_info"
            }
        } catch (t: Throwable) {
            "ошибка: " + (t.message ?: t.javaClass.simpleName)
        }
    }

    private fun argsOf(call: Api.ToolCall): JSONObject {
        val raw = call.args.trim()
        if (raw.isEmpty()) return JSONObject()
        try {
            return JSONObject(raw)
        } catch (e: Exception) {
            /* model прислала кривой json — пробуем вырезать объект */
        }
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            try {
                return JSONObject(raw.substring(start, end + 1))
            } catch (e: Exception) {
                /* ignore */
            }
        }
        val o = JSONObject()
        if (call.name.contains("read") || call.name.contains("list") || call.name.contains("grep") ||
            call.name.contains("find") || call.name.contains("fetch") || call.name.contains("search")
        ) {
            o.put("path", raw.trim().trim('"'))
        }
        return o
    }

    private fun JSONObject.s(key: String): String = optString(key, "").trim()

    private fun JSONObject.i(key: String, def: Int): Int {
        val v = opt(key)
        return when (v) {
            is Int -> v
            is Long -> v.toInt()
            is Double -> v.toInt()
            is String -> v.trim().toIntOrNull() ?: def
            else -> def
        }
    }

    private fun JSONObject.b(key: String, def: Boolean = false): Boolean {
        val v = opt(key)
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", true) || v == "1"
            is Int -> v != 0
            else -> def
        }
    }

    private fun contentOf(o: JSONObject): String {
        var c = o.s("content")
        if (c.isEmpty()) c = o.s("text")
        if (c.isEmpty()) c = o.s("file_content")
        if (c.isEmpty()) c = o.s("code")
        return c
    }

    private fun target(c: Ctx, o: JSONObject, vararg keys: String): Pair<Workspace.Root, String> {
        var path = ""
        for (k in keys) {
            path = o.s(k)
            if (path.isNotEmpty()) break
        }
        if (path.isEmpty()) path = o.s("dir")
        if (path.isEmpty()) path = o.s("folder")
        if (path.isEmpty()) throw IllegalArgumentException("не указан путь (поле path)")
        path = path.trim().trim('`', '"', '\'').removePrefix("./")
        return c.ws.resolve(path)
    }

    private fun deny(c: Ctx): String =
        "запрещено: в настройках выключен переключатель «Агент может менять файлы». Попроси пользователя включить его."

    // ---------------- реализации ----------------

    private fun listFiles(c: Ctx, o: JSONObject): String {
        val pair = target(c, o, "path")
        val depth = o.i("depth", 2).coerceIn(1, 4)
        val max = o.i("max_items", 150).coerceIn(10, 600)
        val lines = c.ws.treeListing(pair.first, pair.second, depth, max)
        val head = "Папка ${c.ws.display(o.s("path"))}\n"
        if (lines.first.isEmpty()) return head + "(пусто или нет доступа)"
        return head + lines.first.joinToString("\n") +
            if (lines.second > max) "\n…(показаны первые $max позиций из ${lines.second})" else ""
    }

    private fun readFile(c: Ctx, o: JSONObject): String {
        val path = o.s("path")
        val pair = target(c, o, "path")
        val root = pair.first
        val rel = pair.second
        if (rel.isNotEmpty() && root.isDir(rel)) {
            val lines = c.ws.treeListing(root, rel, 2, 120)
            return "«$path» — это папка. Её содержимое:\n" + lines.first.joinToString("\n")
        }
        val raw = root.read(rel, MAX_READ)
        if (raw.isEmpty() && root.size(rel) == 0L && !root.exists(rel)) return "ошибка: файла нет: ${c.ws.display(path)}"
        val all = raw.lines()
        val start = (o.i("start_line", 1).coerceAtLeast(1))
        val count = o.i("lines", 250).coerceIn(1, 700)
        val from = (start - 1).coerceIn(0, all.size)
        val to = (from + count).coerceAtMost(all.size)
        val sb = StringBuilder()
        sb.append("Файл ${c.ws.display(path)} · всего строк: ${all.size}")
        if (raw.length >= MAX_READ - 1) sb.append(" · содержимое обрезано по лимиту")
        sb.append('\n')
        for (i in from until to) {
            sb.append(String.format("%5d| ", i + 1)).append(all[i]).append('\n')
        }
        if (to < all.size) {
            sb.append("…(ещё ").append(all.size - to).append(" строк — читай со start_line=").append(to + 1).append(")")
        }
        return sb.toString().trimEnd()
    }

    private fun writeFile(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val path = o.s("path")
        if (path.isBlank()) return "ошибка: не указан path"
        var content = contentOf(o)
        if (content.isEmpty()) return "ошибка: пустое содержимое (content)"
        val pair = target(c, o, "path")
        if (pair.second.isEmpty()) return "ошибка: path должен указывать на файл, а не на папку"
        if (!pair.first.writable) return "ошибка: корень «${pair.first.label}» только для чтения"
        val append = o.b("append")
        val existed = pair.first.exists(pair.second)
        if (content.endsWith("…(обрезано)") || content.contains("...остальное без изменений")) {
            return "ошибка: похоже, содержимое обрезано. Передай файл целиком."
        }
        val ok = pair.first.write(pair.second, content, append)
        if (!ok) return "ошибка: не удалось записать ${c.ws.display(path)} (нет прав?)"
        val lines = content.count { it == '\n' } + 1
        return (if (existed && !append) "перезаписан " else if (append) "дописано в " else "создан ") +
            "${c.ws.display(path)} · ${content.toByteArray(Charsets.UTF_8).size} байт · $lines строк"
    }

    private fun editFile(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val path = o.s("path")
        val find = if (o.has("find")) o.opt("find").toString() else o.s("old_text")
        val replace = if (o.has("replace")) o.opt("replace").toString()
            else if (o.has("new_text")) o.opt("new_text").toString() else ""
        if (find.isEmpty()) return "ошибка: не указан find"
        val pair = target(c, o, "path")
        if (pair.second.isEmpty()) return "ошибка: path должен указывать на файл"
        if (!pair.first.writable) return "ошибка: корень «${pair.first.label}» только для чтения"
        if (!pair.first.exists(pair.second)) return "ошибка: файла нет: ${c.ws.display(path)}. Сначала создай его через write_file."
        val text = pair.first.read(pair.second, MAX_READ)
        if (text.contains(find)) {
            val hits = text.split(find).size - 1
            val out = if (o.b("all")) text.replace(find, replace) else text.replaceFirst(find, replace)
            return if (pair.first.write(pair.second, out, false)) {
                "готово: замен " + (if (o.b("all")) hits else 1) + " из $hits вхождений в ${c.ws.display(path)}"
            } else "ошибка: не удалось записать ${c.ws.display(path)}"
        }
        val lower = text.lowercase()
        val where = lower.indexOf(find.lowercase().take(40))
        val hint = if (where >= 0) {
            val from = (where - 60).coerceAtLeast(0)
            "Рядом в файле есть:\n" + text.substring(from, (where + find.length + 60).coerceAtMost(text.length))
        } else {
            "Первые строки файла:\n" + text.lines().take(12).joinToString("\n")
        }
        return "ошибка: такой текст не найден ровно (возможно, съехали пробелы/отступы). $hint"
    }

    private fun makeDir(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val path = o.s("path")
        val pair = target(c, o, "path")
        if (pair.second.isEmpty()) return "папка ${pair.first.label}/ уже существует"
        return if (pair.first.mkdir(pair.second)) "создана папка ${c.ws.display(path)}"
        else "ошибка: не удалось создать ${c.ws.display(path)}"
    }

    private fun deletePath(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val path = o.s("path")
        val pair = target(c, o, "path")
        if (pair.second.isEmpty()) return "ошибка: нельзя удалить корень целиком — укажи конкретный файл/папку"
        if (!pair.first.writable) return "ошибка: корень «${pair.first.label}» только для чтения"
        if (!pair.first.exists(pair.second)) return "ошибка: ничего нет по пути ${c.ws.display(path)}"
        val wasDir = pair.first.isDir(pair.second)
        return if (pair.first.delete(pair.second)) "удалено ${c.ws.display(path)}" + if (wasDir) " (со всем содержимым)" else ""
        else "ошибка: не удалось удалить ${c.ws.display(path)}"
    }

    private fun movePath(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val from = o.s("from")
        val to = o.s("to")
        if (from.isBlank() || to.isBlank()) return "ошибка: нужны from и to"
        val src = c.ws.resolve(from)
        val dst = c.ws.resolve(to)
        if (src.first.label != dst.first.label) {
            // перенос между корнями: копируем содержимое и удаляем оригинал
            val text = src.first.read(src.second, MAX_READ)
            if (text.isEmpty() && src.first.size(src.second) > 0) return "ошибка: файл слишком большой/бинарный для переноса между папками"
            if (!dst.first.write(dst.second, text, false)) return "ошибка: не удалось записать ${c.ws.display(to)}"
            src.first.delete(src.second)
            return "скопировано ${c.ws.display(from)} → ${c.ws.display(to)} (между разными папками)"
        }
        return if (src.first.move(src.second, dst.second)) "${c.ws.display(from)} → ${c.ws.display(to)}"
        else "ошибка: не удалось переместить"
    }

    private fun findFiles(c: Ctx, o: JSONObject): String {
        val query = o.s("query").lowercase()
        val ext = o.s("ext").removePrefix(".").lowercase()
        val limit = o.i("limit", 60).coerceIn(5, 400)
        val path = o.s("path")
        val roots = if (path.isBlank()) c.ws.roots() else listOf(c.ws.resolve(path).first)
        val out = ArrayList<String>()
        for (r in roots) {
            if (out.size >= limit) break
            val files = c.ws.walkFiles(r, "", limit) { p ->
                val low = p.lowercase()
                (query.isEmpty() || low.contains(query)) &&
                    (ext.isEmpty() || low.endsWith("." + ext))
            }
            for (f in files) {
                val size = f.substringAfterLast('|')
                val name = f.substringBeforeLast('|')
                out.add("${r.label}/$name ($size)")
                if (out.size >= limit) break
            }
        }
        if (out.isEmpty()) return "ничего не найдено по «$query» (искали в: ${roots.joinToString(", ") { it.label }})"
        return "найдено ${out.size}:\n" + out.joinToString("\n")
    }

    private fun grep(c: Ctx, o: JSONObject): String {
        val query = if (o.has("query")) o.s("query") else o.s("pattern")
        if (query.isBlank()) return "ошибка: не указан query"
        val ignoreCase = o.b("ignore_case", true)
        val max = o.i("max_matches", 40).coerceIn(5, 200)
        val path = o.s("path")
        if (path.isBlank()) return "ошибка: укажи path — файл или папку, в которой искать"
        val pair = c.ws.resolve(path)
        val needle = if (ignoreCase) query.lowercase() else query
        val hits = ArrayList<String>()
        val targets = ArrayList<Pair<Workspace.Root, String>>()
        if (pair.second.isNotEmpty() && !pair.first.isDir(pair.second)) {
            targets.add(pair.first to pair.second)
        } else {
            val files = c.ws.walkFiles(pair.first, pair.second, MAX_GREP_FILES) { p ->
                val size = p.substringAfterLast('|').toLongOrNull() ?: 0L
                size in 1..600_000 && Attach.isTextish(p.substringAfterLast('/'), "")
            }
            for (f in files) targets.add(pair.first to f.substringBeforeLast('|'))
        }
        var filesScanned = 0
        for (t in targets) {
            if (hits.size >= max) break
            filesScanned++
            val text = try {
                t.first.read(t.second, MAX_READ)
            } catch (e: Exception) {
                ""
            }
            if (text.isEmpty()) continue
            val lines = text.lines()
            for ((idx, line) in lines.withIndex()) {
                val hay = if (ignoreCase) line.lowercase() else line
                if (hay.contains(needle)) {
                    hits.add("${t.first.label}/${t.second}:${idx + 1}: ${line.trim().take(200)}")
                    if (hits.size >= max) break
                }
            }
        }
        if (hits.isEmpty()) return "совпадений нет: «$query» (просмотрено файлов: $filesScanned)"
        return "совпадений: ${hits.size} (файлов просмотрено $filesScanned)\n" + hits.joinToString("\n")
    }

    private fun scaffold(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val kind = o.s("kind").ifBlank { o.s("type") }.ifBlank { "web-app" }
        val name = o.s("name").ifBlank { return "ошибка: укажи name проекта (латиницей)" }
        val root = c.ws.find(Workspace.PROJECT) ?: return "ошибка: нет папки проекта"
        if (!root.writable) return "ошибка: папка проекта только для чтения"
        if (!Templates.kinds.contains(kind)) {
            return "ошибка: неизвестный kind «$kind». Доступно: " + Templates.kinds.joinToString(", ")
        }
        val res = Templates.create(kind, name, root)
        if (res.first == 0) return "ошибка: не удалось создать файлы"
        return "создан проект «$name» (${res.first} файлов) в ${Workspace.PROJECT}/$name:\n" +
            res.second.joinToString("\n")
    }

    private fun packZip(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val src = c.ws.resolve(o.s("source").ifBlank { return "ошибка: укажи source" })
        if (!src.first.isDir(src.second)) return "ошибка: source должен быть папкой"
        val baseName = src.second.substringAfterLast('/').ifBlank { "проект" }
        val outPath = o.s("out").ifBlank { Workspace.PROJECT + "/" + baseName + ".zip" }
        val out = c.ws.resolve(outPath)
        val file = out.first.child(out.second) ?: return "ошибка: архив можно писать только в локальную папку проекта"
        val n = c.ws.zipDir(src.first.child(src.second) ?: return "ошибка: читаем только локальные папки", file)
        return "упаковано $n файлов → ${c.ws.display(outPath)} (${file.length()} байт)"
    }

    private fun unpackZip(c: Ctx, o: JSONObject): String {
        if (!c.allowWrite) return deny(c)
        val path = o.s("path").ifBlank { return "ошибка: укажи path к .zip" }
        val pair = c.ws.resolve(path)
        val file = pair.first.child(pair.second)
            ?: return "ошибка: распаковывать умею только файлы из папок приложения (вложения/проект)"
        if (!file.name.lowercase().endsWith(".zip")) return "ошибка: пока поддерживаю только .zip"
        val dest = File(c.ws.zipsDir(), file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        try {
            if (dest.exists()) dest.deleteRecursively()
        } catch (e: Exception) {
            /* ignore */
        }
        if (!dest.mkdirs()) return "ошибка: не удалось создать папку для распаковки"
        val n = file.inputStream().use { c.ws.unzip(it, dest, Workspace.MAX_UNZIP_BYTES) }
        val listing = c.ws.treeListing(Workspace.FileRoot("x", dest, false), "", 2, 60)
        return "распаковано файлов: $n → корень «${Workspace.ZIP_PREFIX + dest.name}»\n" + listing.first.joinToString("\n")
    }

    private fun webSearch(o: JSONObject): String {
        val query = o.s("query").ifBlank { o.s("q") }
        if (query.isBlank()) return "ошибка: не указан query"
        val count = o.i("count", 6).coerceIn(1, 10)
        val hits = Web.search(query, count)
        if (hits.isEmpty()) return "поиск не дал результатов по запросу «$query» (нет сети или сервис недоступен). Попробуй переформулировать."
        val sb = StringBuilder("Результаты по «$query»:\n")
        for ((i, h) in hits.withIndex()) {
            sb.append(i + 1).append(". ").append(h.title).append('\n')
            sb.append("   ").append(h.url).append('\n')
            if (h.snippet.isNotBlank()) sb.append("   ").append(h.snippet.take(260)).append('\n')
        }
        sb.append("\nЧтобы прочитать страницу целиком — вызови web_fetch с её url.")
        return sb.toString().trimEnd()
    }

    private fun webFetch(o: JSONObject): String {
        var url = o.s("url").ifBlank { o.s("link") }
        if (url.isBlank()) return "ошибка: не указан url"
        if (!url.startsWith("http")) url = "https://" + url
        val text = Web.readPage(url, o.i("max_chars", 12000).coerceIn(1000, 40000))
        if (text.isBlank()) return "ошибка: страницу не удалось загрузить: $url"
        return url + " — вот текст страницы:\n" + text
    }

    private fun deviceInfo(c: Ctx, rootsHint: String): String {
        val sb = StringBuilder()
        sb.append("Устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        val free = try {
            StatFs(c.ctx.filesDir.absolutePath).availableBytes
        } catch (e: Exception) {
            0L
        }
        sb.append("Свободно в памяти приложения: ").append(free / 1024 / 1024).append(" МБ\n")
        sb.append("Доступные папки (корни):\n").append(rootsHint)
        return sb.toString().trimEnd()
    }

    // ---------------- фолбэк-протокол: действия в тексте ответа ----------------

    /**
     * Провайдеры без tools принимают текстовый протокол: модель возвращает
     * `​```actions { "actions": [ { "tool": "...", "args": {...} } ] } `​```.
     */
    fun parseActions(text: String): List<Api.ToolCall> {
        val blocks = ArrayList<String>()
        val fence = Regex("(?is)```(?:actions|json|tool_calls|tools)?\\s*(\\{.*?\\})\\s*```")
        for (m in fence.findAll(text)) {
            val body = m.groupValues[1]
            if (body.contains("\"actions\"") || body.contains("\"tool\"") || body.contains("\"name\"")) blocks.add(body)
        }
        val trimmed = text.trim()
        if (blocks.isEmpty() && trimmed.startsWith("{") && trimmed.endsWith("}")) blocks.add(trimmed)
        if (blocks.isEmpty()) return emptyList()
        val out = ArrayList<Api.ToolCall>()
        for (b in blocks) {
            val obj = try {
                JSONObject(b)
            } catch (e: Exception) {
                null
            }
            if (obj == null) continue
            if (obj.has("actions")) {
                val arr = obj.optJSONArray("actions") ?: continue
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    out.add(callFrom(a, i))
                }
            } else if (obj.has("tool") || obj.has("name")) {
                out.add(callFrom(obj, 0))
            }
        }
        return out.filter { it.name.isNotBlank() }
    }

    private fun callFrom(o: JSONObject, i: Int): Api.ToolCall {
        val name = if (o.has("tool")) o.s("tool") else o.s("name")
        val args = when {
            o.has("args") -> o.optJSONObject("args")?.toString() ?: "{}"
            o.has("arguments") -> o.optJSONObject("arguments")?.toString() ?: o.opt("arguments")?.toString() ?: "{}"
            o.has("parameters") -> o.optJSONObject("parameters")?.toString() ?: "{}"
            else -> {
                val copy = JSONObject(o.toString())
                copy.remove(if (o.has("tool")) "tool" else "name")
                copy.toString()
            }
        }
        return Api.ToolCall("txt_" + System.currentTimeMillis() + "_" + i, name.trim(), args)
    }

    /** Короткая строка для журнала действий под сообщением. */
    fun describe(call: Api.ToolCall): String {
        val o = try {
            JSONObject(call.args.ifBlank { "{}" })
        } catch (e: Exception) {
            JSONObject()
        }
        val name = call.name.trim().removePrefix("function.")
        val path = o.s("path").ifBlank { o.s("query") }.ifBlank { o.s("url") }.ifBlank { o.s("name") }
        val icon = when (name) {
            "list_files", "find_files", "grep" -> "🔎"
            "read_file" -> "📖"
            "write_file", "edit_file", "make_dir" -> "✏️"
            "delete_path", "move_path" -> "🗑"
            "scaffold_project" -> "🏗"
            "pack_zip", "unpack_zip" -> "🗜"
            "web_search", "web_fetch" -> "🌐"
            "device_info" -> "📱"
            else -> "⚙️"
        }
        val label = when (name) {
            "list_files" -> "смотрит " + path.ifBlank { "проект" }
            "read_file" -> "читает " + path
            "write_file" -> "пишет " + path
            "edit_file" -> "правит " + path
            "make_dir" -> "создаёт папку " + path
            "delete_path" -> "удаляет " + path
            "move_path" -> "переносит " + o.s("from") + " → " + o.s("to")
            "find_files" -> "ищет файлы " + path
            "grep" -> "ищет «" + o.s("query") + "»"
            "scaffold_project" -> "создаёт проект " + path + " (" + o.s("kind") + ")"
            "pack_zip" -> "пакует архив"
            "unpack_zip" -> "распаковывает " + path
            "web_search" -> "ищет в интернете: " + path
            "web_fetch" -> "читает страницу " + path
            "device_info" -> "смотрим устройство"
            else -> name + " " + path
        }
        return icon + " " + label.trim()
    }
}
