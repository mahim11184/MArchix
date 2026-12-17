# MArchix
**Powerful inside. Clean outside.**

Lightweight native Android file manager built with Kotlin.

## 0.1.0
- Native Android UI, no WebView.
- Browse a folder selected with Android Storage Access Framework.
- Open files with installed apps.
- Create folders.
- Folders sorted before files, alphabetically.
- Minimal dependencies.

GitHub Actions builds a debug APK on every push to main. Download the **MArchix-debug-apk** artifact from the workflow run.

Build workflow now installs Android SDK platform 35 explicitly.

Build pipeline updated to use the runner-provided Android SDK.

CI now uses the preinstalled Android SDK on GitHub runners.
