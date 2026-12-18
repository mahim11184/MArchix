# MArchix

**Powerful inside. Clean outside.**

A native Kotlin Android file manager with a clean, compact interface and practical file tools.

## Current features
- Browse a chosen folder using Android's Storage Access Framework.
- Optional Android 11+ **Manage all files** access for broad shared-storage management.
- Search, hidden-file visibility, and sorting.
- Multi-select, copy, cut, paste, rename, share, details, and recursive delete.
- Create folders and text files.
- Create and extract ZIP archives.
- Open files with compatible installed apps.
- Remember the selected storage folder.

## Storage access notes
MArchix does not silently get storage access. On Android 11 and newer, use **Manage all files access** in the app and approve it in Android Settings. This enables broad access to shared storage. Android still restricts certain protected locations (including other apps' private data directories); no ordinary file manager can bypass those platform protections. If you do not grant all-files access, choose a folder through Android's system folder picker.

## Build
GitHub Actions builds a debug APK on pushes to `main`. Download the `MArchix-debug-apk` artifact from the latest successful workflow run.

## Roadmap
This is an actively developing file manager, not yet a complete ZArchiver replacement. Advanced archive formats (RAR/7z/TAR), encrypted archives, archive browsing without extraction, and network storage are not implemented yet.


Launcher icon: uses the supplied MArchix artwork as a single shared WebP resource for legacy and adaptive launchers.


### Branding and home screen
The launcher uses the supplied MArchix artwork as an optimized PNG at `app/src/main/res/drawable/icon.png`. The home screen uses frosted-blue storage and Downloads tiles with dedicated vector icons.
