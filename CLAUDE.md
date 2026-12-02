# Ringbuch Tagebuch – Android

Native Android-Hülle (Kotlin, WebView) um die Web-App web/ringbuch.html für ein Galaxy Fold 5.
Die vollständige Spezifikation steht in docs/SPEC.md. Lies sie vor jeder größeren Änderung.

## Regeln
- Oberfläche und Texte sind deutsch.
- web/ringbuch.html ist die gemeinsame Quelle mit dem Claude-Artifact. Nur minimal ändern und
  native Funktionen immer hinter `if (window.RingbuchNative)` einhängen, damit sie im Browser weiter läuft.
- Paketname de.ringbuch.tagebuch und der Signaturschlüssel werden nie geändert.
- versionName/versionCode kommen aus dem Git-Tag (RELEASE_TAG), nie von Hand eintragen.
- Keine Secrets, Keystores oder Tokens ins Repo. Keystore-Dateien stehen in .gitignore.
- Neue Version = Tag vX.Y.Z pushen; der Workflow .github/workflows/release.yml baut und veröffentlicht.
- Vor jedem Commit: ./gradlew lintDebug testDebugUnitTest.
- Arbeite die Meilensteine aus docs/SPEC.md Abschnitt 9 der Reihe nach ab, ein Meilenstein pro Branch/PR.
