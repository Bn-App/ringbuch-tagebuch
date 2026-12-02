# Ringbuch Tagebuch – Android

Android-App (Kotlin + WebView) für das Ringbuch-Tagebuch auf dem Galaxy Fold 5.
Die App enthält **keine Tagebuch-Einträge**: Einträge liegen nur auf dem Handy und in der eigenen Google-Drive-Sicherung.

- Spezifikation: [docs/SPEC.md](docs/SPEC.md)
- Regeln für Claude Code: [CLAUDE.md](CLAUDE.md)
- Neue Version veröffentlichen: `git tag vX.Y.Z && git push origin vX.Y.Z` → GitHub Actions baut eine signierte APK und legt sie unter Releases ab. Die App holt sie über „Nach Updates suchen“.
