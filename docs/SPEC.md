# Ringbuch Tagebuch – Android-App: Spezifikation

Stand: 2. Dezember 2026. Diese Datei gehört als `docs/SPEC.md` ins Repo. Claude Code liest sie über `CLAUDE.md` (siehe `STARTPROMPT.md`).

Quelle der Wahrheit für Aussehen und Bedienung ist die bestehende Web-App `ringbuch.html` (Claude-Artifact „Ringbuch Tagebuch“). Die Android-App soll sich genauso anfühlen und zusätzlich echte Systemfunktionen nutzen.

---

## 1. Empfohlener Stack: Kotlin-Hülle mit WebView (Hybrid)

**Empfehlung:** Eine native Kotlin-App (Jetpack, `AppCompatActivity`), deren Oberfläche die vorhandene `ringbuch.html` in einer WebView ist. Alles, was das Web nicht kann, macht Kotlin und reicht es über eine JavaScript-Brücke an die Seite durch.

Warum nicht komplett neu in Jetpack Compose?

| | WebView-Hybrid (empfohlen) | Komplett Compose |
|---|---|---|
| Aufwand bis zur ersten Version | Tage | Wochen (Doppelseite, Zeichnen, Smileys, Diagramm, Cover-Designer alles neu) |
| Eine Codebasis für Artifact und App | Ja, dieselbe HTML-Datei | Nein, zwei getrennte Apps |
| Fingerabdruck, Benachrichtigung, Drive, Faltkante, Updates | Nativ über die Brücke, voll möglich | Nativ |
| Zeichnen mit Stift/Finger | Canvas im Browser, auf dem Fold 5 flüssig genug | Etwas flüssiger |

Wenn später einzelne Teile nativ werden sollen (z. B. Zeichenfläche), lässt sich das schrittweise umbauen.

**Technische Eckdaten**

- Sprache Kotlin, Build mit Gradle (Kotlin DSL), Android Gradle Plugin aktuell, JDK 17
- `minSdk 29` (Android 10), `targetSdk` und `compileSdk` = aktuelle stabile API (35 oder neuer)
- Paketname: `de.ringbuch.tagebuch` (vor dem ersten Release festlegen, danach nie mehr ändern)
- Bibliotheken: `androidx.webkit` (WebViewAssetLoader), `androidx.biometric`, `androidx.window` (WindowManager), `androidx.work`, `okhttp`, `kotlinx-serialization-json`, `androidx.credentials` + `play-services-auth` (Google-Anmeldung für Drive)
- Keine Google-Play-Veröffentlichung nötig. Installation per APK aus GitHub Releases.

## 2. Projektstruktur

```
ringbuch-android/
├─ CLAUDE.md                     ← Regeln für Claude Code
├─ docs/SPEC.md                  ← diese Datei
├─ web/ringbuch.html             ← Original aus dem Artifact (wird beim Build nach assets kopiert)
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ assets/web/             ← per Gradle-Task aus /web befüllt
│     ├─ assets/shim.js          ← stellt window.claude.use(...) nach
│     ├─ java/de/ringbuch/
│     │  ├─ MainActivity.kt      ← WebView, Lebenszyklus, Sperre
│     │  ├─ bridge/NativeBridge.kt   ← @JavascriptInterface
│     │  ├─ store/LocalStore.kt  ← JSON-Dokumente + Bilder im App-Speicher
│     │  ├─ lock/BiometricLock.kt
│     │  ├─ notify/MoodReminder.kt, BootReceiver.kt
│     │  ├─ drive/DriveBackup.kt, DriveBackupWorker.kt
│     │  ├─ fold/FoldObserver.kt
│     │  └─ update/AppUpdater.kt, InstallResultReceiver.kt
│     └─ res/
└─ .github/workflows/release.yml
```

## 3. WebView und Brücke

### 3.1 Laden der Seite
- `WebViewAssetLoader` mit Domain `https://appassets.androidplatform.net/assets/web/ringbuch.html`. Kein `file://`.
- `javaScriptEnabled = true`, `domStorageEnabled = true`, `allowFileAccess = false`, `allowContentAccess = false`.
- Externe Links (`http/https` außerhalb der Asset-Domain) im Browser öffnen, nie in der WebView.
- Dateiauswahl für Sticker-Fotos: `WebChromeClient.onShowFileChooser` mit `ActivityResultContracts.PickVisualMedia` (Fotoauswahl, keine Speicherberechtigung nötig).
- Zurück-Taste: erst an die Seite geben (`window.Ringbuch?.onBack?.()` liefert `true`, wenn sie es selbst behandelt), sonst App schließen.
- Kantenlos: `enableEdgeToEdge()`, Systemleisten-Insets als CSS-Variablen an die Seite geben (`--safe-top` usw.).

### 3.2 Speicher: `window.claude.use` nachbauen (Shim)
Die HTML-Datei nutzt heute diese Artifact-Schnittstellen (geprüft im Quelltext):

- `window.claude.use('db')` → `db.doc(path)`, `.collection(name)`, `.get()` (liefert `{exists, data()}` bzw. `{docs:[{id, data()}]}`), `.set(...)`
- `window.claude.use('user')` → `user.id()`
- `window.claude.use('assets')` → `assets.upload(blob)` → `{id}`, `assets.delete(id)`, Bilder per URL anzeigen
- `window.claude.use('mcp')` → `callTool(DRIVE, 'create_file' | 'trash_file' | ..., args)` für das Drive-Backup
- `localStorage` als Rückfall

**Vorgehen:** Eine `shim.js` wird per `WebViewCompat.addDocumentStartJavaScript` vor der Seite eingespielt und definiert `window.claude.use` mit genau der Teilmenge, die `ringbuch.html` aufruft. Dahinter steckt `LocalStore.kt`:

- Dokumente als JSON-Dateien unter `filesDir/db/<pfad>.json` (Pfad wie im Artifact, Benutzer-ID fest `local`).
- Bilder unter `filesDir/assets/<uuid>.<ext>`, ausgeliefert über einen eigenen Pfad des Asset-Loaders (`/userassets/<id>`).
- Atomar schreiben (temporäre Datei, dann umbenennen).
- `use('mcp')` gibt `null` zurück; das Drive-Backup läuft stattdessen nativ (Abschnitt 6). Die Seite zeigt dafür über `window.RingbuchNative` einen eigenen Knopf.

So bleibt `ringbuch.html` fast unverändert und funktioniert weiter als Artifact. Änderungen an der HTML nur dort, wo native Funktionen eingehängt werden, und immer mit Prüfung `if (window.RingbuchNative)`.

### 3.3 Native Schnittstelle `window.RingbuchNative`
Asynchrone Aufrufe laufen über Promise-IDs: JS ruft `RingbuchNative.call(id, method, jsonArgs)`, Kotlin antwortet mit `evaluateJavascript("window.__nativeResolve(id, result)")`.

| Methode | Zweck |
|---|---|
| `getAppInfo()` | Versionsname, Versionscode |
| `unlock()` | Fingerabdruck-Abfrage, Ergebnis `ok` / `cancel` / `unavailable` |
| `setReminder({hour, minute, enabled})` | tägliche Stimmungs-Erinnerung planen |
| `driveStatus()`, `driveConnect()`, `driveBackupNow()`, `driveRestore(fileId)`, `driveList()` | Drive |
| `checkForUpdate()`, `installUpdate()` | Update über GitHub |
| `share(text|imagePng)` | optional: Seite als Bild teilen |

Ereignisse von Kotlin an die Seite: `window.Ringbuch.onFold(info)`, `window.Ringbuch.onResume()`, `window.Ringbuch.openDay('yyyy-mm-dd')`.

## 4. Fingerabdruck und PIN

- `androidx.biometric.BiometricPrompt` mit `BIOMETRIC_STRONG or BIOMETRIC_WEAK`. Titel „Ringbuch entsperren“, Negativ-Knopf „PIN verwenden“.
- Ablauf: App-Start oder Rückkehr nach mehr als 60 Sekunden im Hintergrund → Seite wird abgedeckt (natives Overlay, damit kein Inhalt in der App-Vorschau sichtbar ist) → Fingerabdruck → bei Abbruch die vorhandene 4-stellige PIN der Web-App.
- `FLAG_SECURE` nur, wenn in den Einstellungen „Screenshots erlauben“ aus ist (standardmäßig erlaubt, auf Wunsch der Nutzerin bzw. des Nutzers). Dann sind auch die Seiten in „Letzte Apps“ verdeckt.
- Der WebAuthn-Versuch aus dem Artifact (`navigator.credentials`) wird in der App nicht genutzt, wenn `window.RingbuchNative` vorhanden ist.
- Ehrlich bleiben: Die Sperre ist ein Sichtschutz. Für echte Verschlüsselung später optional `EncryptedFile` mit einem Schlüssel im Android Keystore, der an die Biometrie gebunden ist.

## 5. Benachrichtigung zur Stimmungszeit

- Berechtigung `POST_NOTIFICATIONS` beim ersten Einschalten der Erinnerung erfragen.
- Kanal „Tägliche Erinnerung“, Text z. B. „Wie war dein Tag? Trag deine Stimmung ein.“
- Planung mit `AlarmManager.setAndAllowWhileIdle` (wenige Minuten Toleranz, keine Sonderberechtigung). Nach dem Auslösen den nächsten Tag planen.
- `BootReceiver` (`RECEIVE_BOOT_COMPLETED`) und Zeitzonen-/Uhrzeitwechsel planen neu.
- Keine Benachrichtigung, wenn für heute schon eine Stimmung eingetragen ist (Kotlin liest das Stimmungs-Dokument aus `LocalStore`).
- Tippen öffnet die App direkt auf der heutigen Seite.

## 6. Google-Drive-Sicherung

- Anmeldung mit Credential Manager (Google-Konto) und `Identity.getAuthorizationClient(...).authorize(...)` mit Scope `https://www.googleapis.com/auth/drive.file`. Dieser Scope sieht nur Dateien, die die App selbst angelegt hat. Das reicht und ist die datenschutzfreundliche Wahl.
- Voraussetzung (Benny macht das einmal in der Google Cloud Console): Projekt anlegen, Drive API aktivieren, OAuth-Zustimmungsbildschirm (extern, Testnutzer = eigenes Konto), OAuth-Client vom Typ **Android** mit Paketname und **SHA-1 des Release-Schlüssels** (und einen zweiten für den Debug-Schlüssel).
- Upload über Drive REST v3 (`multipart`) mit OkHttp in den Ordner „Ringbuch-Tagebuch“, Dateiname `ringbuch-backup-JJJJ-MM-TT.json`. Inhalt: alle Dokumente aus `LocalStore` plus Bilder als Base64 (bei Bedarf später als ZIP).
- Die letzten 3 Sicherungen behalten, ältere löschen (wie im Artifact).
- Täglich automatisch per `WorkManager` (`PeriodicWorkRequest`, 24 h, nur mit Netz) und auf Knopfdruck.
- Wiederherstellen: Liste der Sicherungen anzeigen, Auswahl ersetzt den lokalen Stand nach Bestätigung.
- Übernahme der Artifact-Daten: Da das Artifact schon nach Drive sichert, kann die App beim ersten Start eine solche Sicherung importieren. Achtung: Wegen `drive.file` sieht die App fremd angelegte Dateien nicht. Lösung: Import über die Android-Dateiauswahl (`ACTION_OPEN_DOCUMENT`, Drive erscheint dort als Quelle).

## 7. Faltkante des Galaxy Fold 5

- `WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)` in `lifecycleScope` mit `repeatOnLifecycle(STARTED)` beobachten.
- Aus dem `FoldingFeature` an die Seite melden: `{state: 'flat'|'half', orientation: 'vertical'|'horizontal', x, y, width, height}` (in CSS-Pixeln umgerechnet, also durch `displayMetrics.density` teilen), oder `null` auf dem Außendisplay.
- Die Seite legt die Ringe genau auf die gemeldete Kante (statt nur auf die Bildschirmmitte) und zeigt bei `null` eine Einzelseite.
- Halb aufgeklappt (Tischmodus, Kante waagerecht): optional oben die Seite, unten die Werkzeugleiste.
- `android:resizeableActivity="true"` und `configChanges` für `screenSize|smallestScreenSize|screenLayout|orientation|density`, damit beim Auf- und Zuklappen die WebView nicht neu geladen wird.

## 8. Update auf Knopfdruck über GitHub Releases

### 8.1 Ablauf aus Sicht von Benny
Einstellungen → „Nach Updates suchen“ → „Version 1.3.0 verfügbar (installiert: 1.2.0)“ mit den Release-Notizen → „Jetzt aktualisieren“ → Fortschritt → Android fragt „Möchtest du diese App aktualisieren?“ → fertig, Daten bleiben erhalten.

### 8.2 Ablauf technisch
1. `GET https://api.github.com/repos/Bn-App/ringbuch-tagebuch/releases/latest` mit Header `Accept: application/vnd.github+json`.
2. `tag_name` (z. B. `v1.3.0`) mit `BuildConfig.VERSION_NAME` vergleichen (semantisch, Zahl für Zahl).
3. Im Release das Asset mit Endung `.apk` suchen, dazu `<name>.apk.sha256`.
4. Prüfen, ob die App installieren darf: `packageManager.canRequestPackageInstalls()`. Falls nicht, Einstellungsseite `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` mit `package:`-URI öffnen und danach erneut versuchen.
5. APK mit OkHttp nach `cacheDir/updates/` laden, Fortschritt an die Seite melden.
6. SHA-256 vergleichen. Zusätzlich das Signaturzertifikat der geladenen APK (`getPackageArchiveInfo(..., GET_SIGNING_CERTIFICATES)`) mit dem der installierten App vergleichen. Bei Abweichung abbrechen.
7. Installation über `PackageInstaller`: Session mit `MODE_FULL_INSTALL` (`setRequireUserAction(USER_ACTION_NOT_REQUIRED)` ab API 31 versuchen, Android fragt trotzdem, wenn nötig), APK in die Session schreiben, `commit` mit `PendingIntent` an `InstallResultReceiver`.
8. Im Receiver: `STATUS_PENDING_USER_ACTION` → mitgeliefertes `EXTRA_INTENT` starten (Bestätigungsdialog). `STATUS_SUCCESS` → nichts tun (App startet neu). Fehler → Meldung an die Seite.

Vorlage: `vorlagen/app/src/main/java/de/ringbuch/update/AppUpdater.kt`.

### 8.3 Manifest
```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />

<receiver android:name=".update.InstallResultReceiver" android:exported="false" />
```

### 8.4 Regeln, damit Updates immer funktionieren
- **Immer derselbe Signaturschlüssel.** Android installiert ein Update nur, wenn die neue APK mit demselben Schlüssel signiert ist. Geht der Schlüssel verloren, muss die App deinstalliert werden (Daten weg, außer Drive-Sicherung). Keystore und Passwörter an zwei Orten sichern (z. B. Passwortmanager plus USB-Stick).
- **`versionCode` muss steigen.** Er wird im Workflow aus dem Tag berechnet: `v1.3.7` → `1*10000 + 3*100 + 7 = 10307`.
- **Repository öffentlich** (zumindest die Releases). Bei einem privaten Repo bräuchte die App ein GitHub-Token, das jeder aus der APK auslesen könnte. Wenn der Code privat bleiben soll: Code im privaten Repo, Releases in ein zweites, öffentliches Repo `ringbuch-releases` veröffentlichen (Workflow-Option ist in der Vorlage beschrieben).
- Die ersten Installationen und auch Debug-Builds: Debug-APKs sind mit einem anderen Schlüssel signiert und können nicht über eine Release-Version installiert werden (und umgekehrt). Auf dem Fold nur Release-Builds verwenden oder für Debug eine andere `applicationIdSuffix ".debug"` nutzen. Das ist in der Vorlage so vorgesehen.
- GitHub erlaubt ohne Anmeldung 60 API-Aufrufe pro Stunde und IP. Für „auf Knopfdruck“ mehr als genug. Optional einmal täglich still prüfen und einen Punkt am Einstellungs-Symbol zeigen.

### 8.5 GitHub Actions: signierte APK bauen und veröffentlichen
Vorlage: `vorlagen/.github/workflows/release.yml`. Auslöser: ein Tag `v*` wird gepusht.

Einmalige Einrichtung:
1. Keystore erzeugen (auf dem PC, JDK nötig):
   `keytool -genkeypair -v -keystore ringbuch-release.jks -alias ringbuch -keyalg RSA -keysize 4096 -validity 36500`
2. Base64-Version für GitHub: `base64 -w0 ringbuch-release.jks > keystore.b64` (Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("ringbuch-release.jks")) > keystore.b64`)
3. Im Repo unter Settings → Secrets and variables → Actions anlegen: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`ringbuch`), `KEY_PASSWORD`.
4. SHA-1 für Google Cloud: `keytool -list -v -keystore ringbuch-release.jks -alias ringbuch`

Neue Version veröffentlichen:
```
git tag v1.3.0
git push origin v1.3.0
```
Der Workflow baut, signiert, berechnet die Prüfsumme und legt ein Release mit `ringbuch-1.3.0.apk` und `ringbuch-1.3.0.apk.sha256` an. Die Release-Notizen werden automatisch aus den Commits erzeugt und in der App angezeigt.

Signatur in `app/build.gradle.kts` (liest Umgebungsvariablen aus dem Workflow):
```kotlin
val tag = System.getenv("RELEASE_TAG") ?: "v0.0.1"
val (maj, min, pat) = tag.removePrefix("v").split(".").map { it.toInt() }

android {
    namespace = "de.ringbuch"
    defaultConfig {
        applicationId = "de.ringbuch.tagebuch"
        versionName = "$maj.$min.$pat"
        versionCode = maj * 10000 + min * 100 + pat
        buildConfigField("String", "UPDATE_REPO", "\"Bn-App/ringbuch-tagebuch\"")
    }
    signingConfigs {
        create("release") {
            storeFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug { applicationIdSuffix = ".debug" }
    }
    buildFeatures { buildConfig = true }
}
```
ProGuard-Regel nicht vergessen: `-keepclassmembers class de.ringbuch.bridge.NativeBridge { @android.webkit.JavascriptInterface <methods>; }`

## 8a. Notizbuch neben dem Tagebuch

- Startbildschirm: links der Deckel „Mein Notizbuch“, rechts das Tagebuch; auf schmalen Bildschirmen ein Deckel mit Umschalter (⇄). Im aufgeschlagenen Buch wechselt ein Knopf in der Leiste zwischen beiden.
- Durchlaufende Seiten ohne Tagesbezug (Schlüssel `nb-0001`, `nb-0002` …, im selben Speicher wie die Tage, daher gelten PIN und Drive-Sicherung automatisch). Keine Stimmung, kein Rückblick.
- Datum am Rand: Für jeden Schreibtag erscheint das Datum in der Zeile, in der an diesem Tag auf der Seite zuerst geschrieben wurde (berechnet aus `wd` der Striche, Texte und Sticker, nicht gespeichert).
- Ändern/Löschen wie im Tagebuch: am Schreibtag und am Tag danach.
- Blättern nach vorn bis eine Doppelseite hinter die letzte beschriebene Seite (`settings.nbLast`).

## 8b. Zeichenblock (aus dem Notizbuch)
- Öffnet sich über dem Notizbuch (Knopf in der Leiste oder Ringmenü, nur im Notizbuch). Weißes Blatt ohne Linien, Hoch- oder Querformat je nach Bildschirm.
- Blätter werden gesammelt (Übersicht mit Vorschaubildern, Blättern, neues Blatt, Blatt löschen mit Doppeltipp).
- Werkzeuge: Verschieben, Stift, Bleistift, Pinsel, Wasserfarbe, Wachsmalstift, Textmarker, Sprühdose, Farbeimer, Linie, Rechteck, Kreis, Farbe aufnehmen, Radierer; 30 Farben plus eigene Farbe, Größe und Deckkraft je Werkzeug, Rückgängig/Wiederholen.
- Bleistift wie in der ersten Version (feine, leicht körnige Linie in der gewählten Farbe). Buntstift mit Papierkorn-Simulation (Druck, Schichten) und Wischer zum Verwischen.
- Ein Finger malt, zwei Finger zoomen und verschieben. Mit S Pen malt nur der Stift, der Finger verschiebt.
- Speicherung: Bild je Blatt als Asset (App) bzw. lokal (Browser), Liste der Blätter im Dokument `data/users/<uid>/pad`. Damit in der Drive-Sicherung enthalten.
- „Einkleben" legt die Zeichnung ohne leeren Rand als Sticker auf die aktuelle Notizbuchseite (mit Datumsstempel).

## 8c. Bedürfnis-Netz im Stimmungsverlauf
- Netzdiagramm mit sechs Bereichen (Grundbedürfnisse, Sinnhaftigkeit, Autonomie, Kompetenz, Bindung, Lebensfreude), Stand heute; gestrichelt der Stand vor 4 Wochen.
- Grüne Fläche = genährt („Gutgetan hat mir heute …“, Gefühle „tut gut“), rote Fläche = belastet (Belastungen, Gefühle „belastet“).
- Rückblick-Sätze in dieser Reihenfolge (endet positiv): f „Heute habe ich mich … gefühlt.“, b „Schwer war heute …“, k „Gutgetan hat mir heute …“, t „Toll fand ich heute …“ (Schönes, auch bei anderen; Begriffe im Akkusativ). t zählt nicht im Bedürfnis-Netz, hat eine eigene Wortwolke „Fand ich toll“. Der Block hat Platz für vier Sätze (`reflTop` = Seitenhöhe − 500).
- Jeder Begriff der Rückblick-Sätze ist einem oder mehreren Bereichen zugeordnet (eingebaute Vorschläge, eigene Begriffe fragt die App einmal ab; Zuordnungen in `settings.areas`, änderbar in den Einstellungen). „keiner“ zählt nicht.
- Start in der Mitte: Am ersten Tag mit Rückblick bekommt jeder Bereich einen Grundstock, der genau halb füllt (verblasst wie ein Eintrag).
- Verblassen: Gewicht eines Eintrags halbiert sich alle 10 Tage; Füllstand = 1 − e^(−Summe/3). Grün = Füllstand(Genährtes) · (1 − D · Füllstand(Belastungen)), D = 0,2 + 0,5 · p², p = Anteil der Rückblick-Tage der letzten 3 Wochen mit Belastung in dem Bereich (mind. 5 Tage als Nenner). Einzelne Belastungen dämpfen leicht, anhaltende deutlich (bis 70 %), nie auf null; Rot zeigt die Belastungen allein. Wer einen Bereich länger nicht erwähnt, sieht ihn sinken.
- Antippen eines Bereichs zeigt, welche Begriffe ihn in den letzten 30 Tagen genährt bzw. belastet haben.

## 8d. Schritte aus Health Connect

- Nur in der App, Schalter „Schritte anzeigen (Health Connect)“ in den Einstellungen (`settings.steps`). Nur lesen: `READ_STEPS`, dazu `READ_HEALTH_DATA_HISTORY`, wenn das Gerät es anbietet (sonst liefert Health Connect nur 30 Tage vor der Freigabe).
- `de.ringbuch.health.StepsReader`: `aggregateGroupByPeriod` mit `StepsRecord.COUNT_TOTAL` pro Kalendertag. Health Connect fasst die Quellen (z. B. Samsung Health, Uhr) ohne Doppelzählung zusammen.
- Brücke: `stepsStatus`, `stepsConnect` (Berechtigungsdialog, bei veraltetem Health Connect Play Store), `stepsDaily {from, to}` → `{"JJJJ-MM-TT": Schritte}`, höchstens 400 Tage pro Abruf.
- Quelle: Einstellung „Schritte von“ (`settings.stepsSrc`, Paketname oder leer = alle nach Health-Connect-Priorität). `stepsSources` liest die Schritt-Einträge der letzten 30 Tage und listet ihre Apps; `stepsDaily` filtert mit `dataOriginFilter`. Liefert Mi Fitness (`com.xiaomi.wearable` / `com.mi.health`) Schritte, wird es beim ersten Laden automatisch gewählt.
- `HealthRationaleActivity` (+ Alias für `VIEW_PERMISSION_USAGE`) öffnet die Datenschutzerklärung, Pflicht für den Dialog.
- Seite: Zwischenspeicher `rb:steps`, Laden beim Start (60 Tage), bei `Ringbuch.onResume` (3 Tage) und beim Öffnen des Verlaufs (Zeitraum). Anzeige neben dem Wochentag (👣), im Verlauf blasse grüne Säulen hinter der Stimmungslinie, Kennzahlen „Schritte am Tag“ (Ø) und „Stimmung an aktiven Tagen“ (obere gegen untere Hälfte der Tage nach Schritten, ab 6 Tagen mit beidem; Unterschied > 0,5 Stufen).

## 8e. Tageszeile und Tages-Häkchen

- Tageszeile neben dem Wochentag (`.dline`): Schritte und die Symbole der gesetzten Häkchen. Antippen öffnet die Tageskarte (`#dayVeil`). Wetter steht ebenfalls in der Zeile, Fotos nur in der Karte.
- Häkchen: `settings.tags = [{id, i (Symbol), n (Name)}]`, Standard ☕ Kaffee, 🍷 Alkohol, 🌳 Draußen, 👥 Leute getroffen, 🏃 Sport, 🧘 Entspannung; höchstens 12, bearbeitbar unter Einstellungen → Tages-Häkchen. Pro Tag `tg: [id]` im Tagesdokument (nur gespeichert, wenn nicht leer).
- Setzen über die Tageskarte, erreichbar auch über den Knopf rechts in der Überschrift „Rückblick auf den Tag“. Gleiche Bearbeitungsregel wie die Seite (heute und gestern).
- Verlauf: je Häkchen Stimmung an Tagen mit gegen ohne (je mindestens 3 Tage), angezeigt ab 0,5 Stufen Unterschied, die deutlichsten drei.

## 8f. Fotos des Tages

- Nur in der App, Schalter „Fotos des Tages zeigen“ (`settings.photos`). Berechtigungen: `READ_MEDIA_IMAGES` (ab Android 14 auch Teilfreigabe `READ_MEDIA_VISUAL_USER_SELECTED`), `ACCESS_MEDIA_LOCATION` für die GPS-Angaben, bis Android 12 `READ_EXTERNAL_STORAGE`.
- `de.ringbuch.photos.DayPhotos` liest den MediaStore nach `DATE_TAKEN` (lokaler Kalendertag). Brücke: `photosStatus`, `photosConnect`, `photosCounts {from,to}`, `photosDay {day}` → `[{id,t}]`, `photosPlaces {day}` → Ortsnamen.
- Bilder über die Asset-Domain: `/_photo/<id>/t` (Vorschau 360 px, `loadThumbnail`) und `/_photo/<id>/f` (längste Seite 1800 px). Ohne Berechtigung 404.
- Orte: GPS aus EXIF (`setRequireOriginal`), Punkte innerhalb 300 m zusammengefasst, höchstens 8, Name über `Geocoder` (Ort/Straße/Sehenswürdigkeit, Ortschaft). Vergangene Tage werden in `rb:places:<Tag>` gemerkt.
- Seite: keine Anzeige in der Tageszeile (Anzahl nur im Zwischenspeicher `rb:photoCnt`), Fotoleiste und Orte in der Tageskarte, große Ansicht mit „Als Sticker einkleben“ (öffnet das Zuschneiden, nur bearbeitbare Tage).

## 8g. Wetter

- Wetter (auch im Browser): Ort einmal unter Einstellungen → „Wetter für“ suchen (Open-Meteo-Geocoding), gespeichert als `settings.wx = {name, lat, lon}` (3 Nachkommastellen). Tageswerte von `api.open-meteo.com` (`past_days` bis 92) bzw. `archive-api.open-meteo.com` für ältere Tage: Wettercode, Höchst-/Tiefstwert, Niederschlag, Sonnenscheindauer, Sonnenauf-/untergang. Zwischenspeicher `rb:wx`, die letzten 6 Tage werden nachgeladen.
- Anzeige: Tageszeile Wettersymbol + Höchstwert, Tageskarte mit Details. Verlauf: „Stimmung an sonnigen Tagen“ (obere gegen untere Hälfte der Tage, ab 6 Tagen).
- Bildschirmzeit wurde wieder entfernt (auf Wunsch); alte Zwischenspeicher `rb:scr` werden gelöscht.

## 9. Meilensteine

1. **M1 Hülle:** Projekt, WebView mit `ringbuch.html`, Shim mit lokalem Speicher, Fotoauswahl, Zurück-Taste. Erste signierte Release-APK über den Workflow (`v0.1.0`) und Installation auf dem Fold.
2. **M2 Update-Knopf:** `AppUpdater`, Anzeige in den Einstellungen. Test: `v0.1.1` taggen und auf dem Gerät per Knopf aktualisieren.
3. **M3 Sperre:** Fingerabdruck, Hintergrund-Sperre, `FLAG_SECURE`.
4. **M4 Erinnerung:** Benachrichtigung zur Stimmungszeit, Neustart-Festigkeit.
5. **M5 Faltkante:** Ringe an der echten Kante, Außendisplay, Tischmodus.
6. **M6 Drive:** Anmeldung, tägliche Sicherung, Wiederherstellen, Import einer Artifact-Sicherung.

## 10. Tests und Abnahme
- Unit-Tests: Versionsvergleich, `versionCode`-Berechnung, `LocalStore` (atomar schreiben, lesen, Sammlung auflisten), Erinnerungs-Planung (nächster Zeitpunkt).
- Gerät: Auf-/Zuklappen ohne Datenverlust während des Schreibens; Update von Version N auf N+1 behält alle Einträge; Flugmodus (alles außer Drive und Update geht); Fingerabdruck abbrechen → PIN.
