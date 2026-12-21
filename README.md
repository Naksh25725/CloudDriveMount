# CloudDrive Mount (Android)

An Android app built with **Kotlin**, **Jetpack Compose (Material 3)**, and the **Storage Access Framework (SAF)** that exposes linked cloud storage accounts (Google Drive + a built-in Demo Virtual Cloud) as a virtual local drive on your phone — **no root required**.

## Architecture

```
Other Android Apps (Files, Gallery, PDF Reader, Text Editor)
                         │
                         ▼  ContentResolver / ACTION_OPEN_DOCUMENT
             ┌───────────────────────────┐
             │  CloudDocumentsProvider   │  (Android SAF DocumentsProvider)
             │  authority: ...documents  │
             └─────────────┬─────────────┘
                           │
            ┌──────────────┴──────────────┐
            ▼                             ▼
┌───────────────────────┐     ┌───────────────────────┐
│  OfflineCacheManager  │     │    CloudProvider      │
│  • Bounded LRU cache  │     │  • GoogleDriveProvider│
│  • Offline pinning    │     │    (REST API v3)      │
│  • TTL expiration     │     │  • DemoCloudProvider  │
│  • Atomic JSON index  │     │    (instant sandbox)  │
└───────────────────────┘     └───────────────────────┘
            ▲
            │  StateFlow
┌───────────┴───────────┐
│    CloudViewModel     │
│  + Jetpack Compose UI │
│  Mount / Browse /     │
│  Accounts / Cache     │
└───────────────────────┘
```

## Core Features

- **Cloud Account Link**: Connect Google Drive via OAuth 2.0 bearer token (or wire Play Services `AuthorizationClient` with your OAuth Client ID + SHA-1). Includes a pre-seeded **Demo Virtual Cloud** so you can test every workflow immediately.
- **Virtual Mount (SAF)**: Exposes mounted accounts as native roots inside Android's Files app and every app's document picker.
- **On-Demand Fetch**: Directories only fetch lightweight metadata. File bytes are downloaded only when opened via `openDocument()`.
- **Write-Back Sync**: Editing a mounted file in another app uploads changes back to the cloud via `ParcelFileDescriptor`'s `onCloseListener`.
- **Offline Cache (LRU)**: App-private `cacheDir` with configurable max size (50 MB – 2 GB), TTL expiry, Wi-Fi-only fetch toggle, offline file pinning, and one-tap eviction.

## Project Files

- `app/src/main/java/com/clouddrivemount/app/saf/CloudDocumentsProvider.kt` — Virtual drive SAF provider
- `app/src/main/java/com/clouddrivemount/app/data/cache/OfflineCacheManager.kt` — Bounded LRU cache + pins + TTL
- `app/src/main/java/com/clouddrivemount/app/data/remote/CloudProvider.kt` — Pluggable backend interface
- `app/src/main/java/com/clouddrivemount/app/data/remote/GoogleDriveProvider.kt` — Google Drive REST v3 adapter
- `app/src/main/java/com/clouddrivemount/app/data/remote/DemoCloudProvider.kt` — Zero-config sandbox cloud
- `app/src/main/java/com/clouddrivemount/app/data/store/AccountStore.kt` — Account & settings persistence
- `app/src/main/java/com/clouddrivemount/app/ui/` — Jetpack Compose screens (`Home`, `Browser`, `Accounts`, `Settings`)

## Step-by-Step: Build & Assemble the APK on Your Phone

### Option A — Recommended: Build via GitHub Actions (Zero Storage Overhead)
Because Android SDK + Gradle + Kotlin compiler need ~2–4 GB of RAM/disk, building in GitHub Actions from your phone is the fastest and cleanest route:
1. Create a new GitHub repository and push this `CloudDriveMount/` folder to `main`.
2. GitHub automatically runs `.github/workflows/build-apk.yml`.
3. Open the **Actions** tab → latest run → download **CloudDriveMount-debug-apk**.
4. Unzip and tap `app-debug.apk` to install (enable *Install unknown apps* if prompted).

### Option B — Build Directly in Termux on Your Phone
*(Requires ~3 GB free storage and 4+ GB RAM recommended.)*
1. Install JDK 17 and Gradle in Termux:
   ```bash
   pkg install openjdk-17 gradle unzip wget
   ```
2. Download Android command-line tools for Linux into `$HOME/android-sdk/cmdline-tools/latest`:
   ```bash
   mkdir -p $HOME/android-sdk/cmdline-tools
   # Download commandlinetools-linux-*_latest.zip from developer.android.com/studio
   unzip commandlinetools-linux-*_latest.zip -d $HOME/android-sdk/cmdline-tools
   mv $HOME/android-sdk/cmdline-tools/cmdline-tools $HOME/android-sdk/cmdline-tools/latest
   export ANDROID_HOME=$HOME/android-sdk
   export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
   ```
3. Accept licenses and install SDK 35 + Build Tools:
   ```bash
   yes | sdkmanager --licenses
   sdkmanager "platforms;android-35" "build-tools;35.0.0"
   ```
4. Build the debug APK:
   ```bash
   cd CloudDriveMount
   gradle assembleDebug --no-daemon
   ```
5. Copy to phone storage and install:
   ```bash
   cp app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/CloudDriveMount.apk
   ```
   Open **Files → Downloads → CloudDriveMount.apk** and install it.

## Using Your Virtual Drive After Install

1. Launch **CloudDrive Mount** — the **Demo Virtual Cloud** is already mounted.
2. Open Android's **Files** app → side menu → **CloudDrive Mount**.
3. Open any file: it downloads on demand into the bounded cache.
4. Pin files in the **Browse** tab to keep them offline even when the cache trims.
5. Go to **Accounts → Google Drive** to connect your Google Drive account.

## Production Hardening Checklist (Before Play Store Release)

- Replace `AccountStore` token storage with Android Keystore / `EncryptedSharedPreferences`.
- Wire interactive OAuth 2.0 via `AuthorizationClient` (Google Play Services) with your OAuth Client ID and release SHA-1 fingerprint.
- Add WorkManager background retry queue for failed write-back uploads when offline.
- Add `android:enableOnBackInvokedCallback="true"` and unit tests for `OfflineCacheManager` LRU eviction.
