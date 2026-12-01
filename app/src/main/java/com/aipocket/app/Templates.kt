package com.aipocket.app

/** Готовые скелеты проектов: агент создаёт их одной командой, потом наполняет файлами. */
object Templates {

    val kinds = listOf("android-app", "web-app", "python-cli", "node-app")

    private fun named(text: String, name: String): String = text.trimIndent().replace("{{NAME}}", name)

    fun create(kind: String, name: String, root: Workspace.Root): Pair<Int, List<String>> {
        val clean = name.trim().ifBlank { "myapp" }
            .replace(Regex("[^A-Za-z0-9._-]"), "-")
            .lowercase()
            .trim('-')
            .ifBlank { "myapp" }
        val files: List<Pair<String, String>> = when (kind) {
            "python-cli" -> pythonCli(clean)
            "node-app" -> nodeApp(clean)
            "android-app" -> androidApp(clean)
            else -> webApp(clean)
        }
        val written = ArrayList<String>()
        for (pair in files) {
            if (root.write(clean + "/" + pair.first, pair.second, false)) written.add(clean + "/" + pair.first)
        }
        return written.size to written
    }

    private fun androidApp(name: String): List<Pair<String, String>> = listOf(
        "README.md" to named(
            """
            # {{NAME}}

            Минимальное Android-приложение (Kotlin, без сторонних библиотек).

            Как собрать:
            * Android Studio: Open -> Run; или
            * ./gradlew assembleDebug  ->  app/build/outputs/apk/debug/app-debug.apk
            (для CI достаточно положить проект в репозиторий с workflow, который гоняет assembleDebug).
            """, name
        ) + "\n",
        "settings.gradle" to named(
            """
            pluginManagement {
                repositories { google(); mavenCentral(); gradlePluginPortal() }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories { google(); mavenCentral() }
            }
            rootProject.name = "{{NAME}}"
            include ':app'
            """, name
        ) + "\n",
        "build.gradle" to named(
            """
            plugins {
                id 'com.android.application' version '8.5.2' apply false
                id 'org.jetbrains.kotlin.android' version '1.9.24' apply false
            }
            """, name
        ) + "\n",
        "gradle.properties" to named(
            """
            org.gradle.jvmargs=-Xmx2g
            android.useAndroidX=true
            kotlin.code.style=official
            """, name
        ) + "\n",
        "app/build.gradle" to named(
            """
            plugins {
                id 'com.android.application'
                id 'org.jetbrains.kotlin.android'
            }
            android {
                namespace 'com.example.{{NAME}}'
                compileSdk 34
                defaultConfig {
                    applicationId "com.example.{{NAME}}"
                    minSdk 24
                    targetSdk 34
                    versionCode 1
                    versionName "1.0"
                }
                compileOptions {
                    sourceCompatibility JavaVersion.VERSION_17
                    targetCompatibility JavaVersion.VERSION_17
                }
                kotlinOptions { jvmTarget = '17' }
            }
            dependencies {
                implementation 'androidx.core:core-ktx:1.12.0'
                implementation 'androidx.appcompat:appcompat:1.6.1'
            }
            """, name
        ) + "\n",
        "app/src/main/AndroidManifest.xml" to named(
            """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application
                    android:allowBackup="true"
                    android:label="{{NAME}}"
                    android:theme="@style/Theme.AppCompat.DayNight">
                    <activity
                        android:name=".MainActivity"
                        android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
            """, name
        ) + "\n",
        "app/src/main/java/com/example/" + name + "/MainActivity.kt" to named(
            """
            package com.example.{{NAME}}

            import android.os.Bundle
            import android.widget.TextView
            import androidx.appcompat.app.AppCompatActivity

            class MainActivity : AppCompatActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val view = TextView(this)
                    view.text = "Привет из {{NAME}}"
                    view.textSize = 22f
                    view.setPadding(48, 96, 48, 0)
                    setContentView(view)
                }
            }
            """, name
        ) + "\n"
    )

    private fun webApp(name: String): List<Pair<String, String>> = listOf(
        "index.html" to named(
            """
            <!doctype html>
            <html lang="ru">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>{{NAME}}</title>
              <link rel="stylesheet" href="styles.css">
            </head>
            <body>
              <main>
                <h1>{{NAME}}</h1>
                <ul id="list"></ul>
                <form id="f">
                  <input id="i" placeholder="Новая задача" autocomplete="off">
                  <button>Добавить</button>
                </form>
              </main>
              <script src="app.js"></script>
            </body>
            </html>
            """, name
        ) + "\n",
        "styles.css" to named(
            """
            :root { color-scheme: light dark }
            body { font-family: system-ui, sans-serif; margin:0; background:#0f1013; color:#eee }
            main { max-width:560px; margin:0 auto; padding:24px 16px }
            ul { list-style:none; padding:0; display:grid; gap:8px }
            li { background:#1a1c22; padding:10px 12px; border-radius:12px; cursor:pointer }
            li.done { opacity:.5; text-decoration:line-through }
            form { display:flex; gap:8px; margin-top:16px }
            input { flex:1; padding:10px 12px; border-radius:12px; border:1px solid #333; background:#141519; color:inherit }
            button { padding:10px 14px; border-radius:12px; border:0; background:#6C5CE7; color:#fff }
            """, name
        ) + "\n",
        "app.js" to named(
            """
            const list = document.getElementById('list');
            const form = document.getElementById('f');
            const input = document.getElementById('i');
            const KEY = 'NAME';
            let items = [];
            try { items = JSON.parse(localStorage.getItem(KEY) || '[]'); } catch (e) { items = []; }

            function save() { localStorage.setItem(KEY, JSON.stringify(items)); }

            function render() {
              list.innerHTML = '';
              items.forEach(function (it, n) {
                const li = document.createElement('li');
                li.textContent = it.text;
                if (it.done) li.classList.add('done');
                li.onclick = function () { items[n].done = !items[n].done; save(); render(); };
                list.appendChild(li);
              });
            }

            form.onsubmit = function (e) {
              e.preventDefault();
              const text = input.value.trim();
              if (!text) return;
              items.push({ text: text, done: false });
              input.value = '';
              save();
              render();
            };

            render();
            """, name
        ).replace("const KEY = 'NAME';", "const KEY = '" + name + "';") + "\n",
        "README.md" to named(
            """
            # {{NAME}}

            Статичное приложение: открой index.html в браузере или залей на любой хостинг.
            Данные хранятся в localStorage.
            """, name
        ) + "\n"
    )

    private fun pythonCli(name: String): List<Pair<String, String>> = listOf(
        "main.py" to named(
            """
            import argparse
            import json
            import os

            STORE = os.path.expanduser("~/.{{NAME}}.json")


            def load():
                if not os.path.exists(STORE):
                    return []
                with open(STORE, encoding="utf-8") as f:
                    return json.load(f)


            def save(items):
                with open(STORE, "w", encoding="utf-8") as f:
                    json.dump(items, f, ensure_ascii=False, indent=2)


            def main():
                p = argparse.ArgumentParser(prog="{{NAME}}", description="CLI-скелет списка дел")
                sub = p.add_subparsers(dest="cmd", required=True)
                add = sub.add_parser("add")
                add.add_argument("text")
                sub.add_parser("list")
                done = sub.add_parser("done")
                done.add_argument("n", type=int)
                args = p.parse_args()

                items = load()
                if args.cmd == "add":
                    items.append({"text": args.text, "done": False})
                    save(items)
                    print("добавлено: " + args.text)
                elif args.cmd == "done":
                    items[args.n - 1]["done"] = True
                    save(items)
                    print("готово")
                else:
                    for i, it in enumerate(items, 1):
                        mark = "x" if it["done"] else " "
                        print(str(i) + ". [" + mark + "] " + it["text"])


            if __name__ == "__main__":
                main()
            """, name
        ) + "\n",
        "requirements.txt" to "",
        "README.md" to named(
            """
            # {{NAME}}

            ```
            python3 main.py add "купить кофе"
            python3 main.py list
            python3 main.py done 1
            ```
            """, name
        ) + "\n"
    )

    private fun nodeApp(name: String): List<Pair<String, String>> = listOf(
        "package.json" to named(
            """
            {
              "name": "{{NAME}}",
              "version": "1.0.0",
              "type": "module",
              "scripts": { "start": "node index.js" }
            }
            """, name
        ) + "\n",
        "index.js" to named(
            """
            import { createServer } from 'node:http';

            const items = [];

            const server = createServer(function (req, res) {
              res.setHeader('content-type', 'application/json; charset=utf-8');
              if (req.method === 'POST') {
                let body = '';
                req.on('data', function (c) { body += c; });
                req.on('end', function () {
                  try { items.push(JSON.parse(body || '{}')); } catch (e) { items.push({ raw: body }); }
                  res.end(JSON.stringify({ ok: true, count: items.length }));
                });
                return;
              }
              res.end(JSON.stringify({ items: items }, null, 2));
            });

            server.listen(3000, function () { console.log('{{NAME}}: http://localhost:3000'); });
            """, name
        ) + "\n",
        "README.md" to named(
            """
            # {{NAME}}

            ```
            npm start   # http://localhost:3000
            curl -X POST -d '{"text":"дело"}' http://localhost:3000
            ```
            """, name
        ) + "\n"
    )
}
