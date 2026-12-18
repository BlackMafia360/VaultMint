<meta name="google-site-verification" content="fs6IC1S4YJtLCs68zt09Kt3D2jhfkB2joosYXDaMn6Q" />


# VaultMint

**Your Secrets. One Secure Vault.**

VaultMint is a lightweight, privacy-first native Android password manager, passkey provider, encrypted cookie vault, and TOTP authenticator built with Kotlin, Jetpack Compose, and Material 3. It combines offline security, zero telemetry, and modern Android integration without proprietary servers, subscriptions, ads, or bloat.

---

## Features

- **Twelve Encrypted Vault Categories**
  - **Passwords & Accounts** (with password history, age & strength analysis, and custom fields)
  - **2FA Authenticator** (RFC 6238 TOTP with `SHA1`/`SHA256`/`SHA512`, custom folders, and QR export)
  - **Passkeys** (Android 14+ FIDO2 / WebAuthn EC P-256 hardware-integrated `CredentialProviderService`)
  - **Website Cookies** (encrypted storage for Cookie-Editor JSON, Netscape `cookies.txt`, and HTTP Cookie Headers with auto-parsing and one-tap header copy)
  - **Bank Cards** (masked card number, expiry, CVV, PIN, billing ZIP, and custom fields)
  - **Crypto Wallets** (network, public address, recovery seed phrase, private key)
  - **Software Licenses** (product name, edition, serial/license key, renewal date)
  - **Recovery Codes** (interactive used/unused checkbox tracking)
  - **API Keys & Tokens** (API keys, access tokens, secrets, endpoint URLs—never exposed in list views)
  - **Secure Notes**
  - **Wi-Fi & Network Credentials** (with scannable `WIFI:` QR code sharing)
  - **Personal Information** (identity, phone, address, and custom fields)
- **Maximum Local Security Architecture**
  - **Argon2id** key derivation with validated, versioned parameters
  - **AES-256-GCM** authenticated encryption with unique 96-bit nonces and item-bound Associated Authenticated Data (AAD)
  - **SQLCipher** full-database encryption for Android Room
  - **Android Keystore** hardware-backed biometric unlock (`BiometricPrompt`, invalidated on biometric enrollment changes and gated by Master Password after reboot)
  - **Quick PIN Unlock** (4–8 digits, Argon2id-wrapped DEK, gated by Master Password after reboot, auto-wipes after 10 failed attempts)
  - **Quick Settings Lock Tile** (`Lock VaultMint` in Android Quick Settings panel)
- **Security Audit Center & Offline Password Health**
  - Live **Vault Security Score** (0–100) with actionable security recommendations on the Home Dashboard
  - **Optional Breach Check (k-Anonymity)**: checks saved passwords against Have I Been Pwned sending only the first 5 characters of the SHA-1 hash (full passwords and hashes never leave your device)
  - Automatic detection of **breached**, **reused**, **weak/short**, **old (180+ days)**, and **2FA-missing** accounts
  - Real-time password reuse & strength warning directly inside the editor
  - **Password History**: keeps the last 10 previous passwords per login with one-tap reveal and restore
- **Secret Visibility, Session & Screen Protection**
  - All secrets hidden by default behind reveal toggles with optional Master Password / Biometric re-authentication
  - Auto-hiding revealed secrets when navigating away
  - Timed clipboard auto-clearing with `EXTRA_IS_SENSITIVE` flagging
  - Configurable `FLAG_SECURE` **Screenshot & Screen Recording Protection** (ON by default, toggleable in Settings with confirmation)
  - Configurable inactivity auto-lock and lock-on-background
  - **Trash / Recycle Bin** with 30-day automatic purge, batch restore, and permanent delete controls
- **Integrated TOTP Authenticator, Folders & Local QR Scanner**
  - RFC 6238 compliant (`SHA1`, `SHA256`, `SHA512`, custom digits/period)
  - Instant search bar, custom folders, and long-press multi-select batch **Move to Folder**
  - Tap-to-copy 2FA code with haptic feedback and automatic **Next Code** preview in the final 5 seconds
  - `otpauth://` URI parsing, local CameraX + ML Kit QR scanning, and 2FA QR export dialog
- **Cryptographic Password & Passphrase Generator**
  - Powered by `java.security.SecureRandom` with Fisher-Yates shuffling
  - Dual modes: **Random Password** (8–64 characters) and memorable **Diceware Passphrase** (3–10 words, customizable separator, capitalization, and random digit)
- **Android Autofill & Passkey Provider**
  - Save & fill credentials across **Chrome** (including Compatibility Mode), **Firefox**, **Brave**, **Edge**, **Samsung Internet**, **Opera**, **Vivaldi**, **DuckDuckGo**, and native Android apps
  - **Trusted Browsers & Certificates**: certificate-pinned verification for major browsers plus one-tap approval for additional installed browsers
  - **Auto-Copy 2FA Code on Autofill**: automatically copies the matching TOTP code when filling a login
  - **Linked Apps & Websites**: manage explicit package/domain autofill bindings per vault item
- **Encrypted Backups, Universal CSV Importer & Portable Export**
  - Self-contained `.vmvault` v2 encrypted backup format (Argon2id + AES-256-GCM), preserving items, custom fields, password history, folders, and autofill bindings
  - **Merge or Replace Restore**: merge `.vmvault` snapshots without losing current entries (skipping duplicates) or replace outright
  - **Universal CSV Importer**: imports Chrome, Bitwarden, and generic CSVs (logins, 2FA TOTP secrets, cards, cookies, Wi-Fi, API keys, recovery codes, notes) with preview confirmation
  - **Portable CSV & JSON Export** (gated behind Master Password verification)
  - Google Drive `appDataFolder` auto-backup integration via `AuthorizationClient` and `WorkManager`
- **Themes & Material You**
  - Dark Mode, Light Mode, Follow System, and **Dynamic Material You** wallpaper colors on Android 12+

---

## Screenshots

<p align="center">
<table>
  <tr>
    <td align="center"><strong>Home Dashboard & Security Score</strong></td>
    <td align="center"><strong>Encrypted Vault & Categories</strong></td>
    <td align="center"><strong>2FA Authenticator & Folders</strong></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/dashboard.jpg" alt="Home Security Overview Dashboard" width="230" /></td>
    <td align="center"><img src="docs/screenshots/vault.jpg" alt="12-Category Encrypted Vault" width="230" /></td>
    <td align="center"><img src="docs/screenshots/authenticator.jpg" alt="Live TOTP Authenticator and Folders" width="230" /></td>
  </tr>
  <tr>
    <td align="center"><strong>Password & Passphrase Generator</strong></td>
    <td align="center"><strong>Security Settings</strong></td>
    <td align="center"><strong>Backup, CSV Import & Autofill</strong></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/generator.jpg" alt="Password and Passphrase Generator" width="230" /></td>
    <td align="center"><img src="docs/screenshots/settings.jpg" alt="VaultMint Security Settings" width="230" /></td>
    <td align="center"><img src="docs/screenshots/settings2.jpg" alt="Encrypted Backup, CSV Import and Autofill" width="230" /></td>
  </tr>
</table>
</p>

---

## Architecture Overview

VaultMint follows **MVVM** and clean separation of concerns:

- **UI Layer (`features/*`, `ui/*`, `navigation/*`)**: Jetpack Compose + Material 3 screens, adaptive `NavigationBar`/`NavigationRail`, configurable `FLAG_SECURE` protection, and Quick Settings Tile.
- **Domain & Security Layer (`core/crypto`, `core/biometric`, `core/security`, `domain/repository`)**: Argon2id KDF, AES-256-GCM AEAD, Keystore biometric DEK wrapping, Quick PIN KDF wrapping, session key zeroization, Security Audit & HIBP k-anonymity client, and clipboard protection.
- **Data & Integration Layer (`core/database`, `core/backup`, `data/*`, `features/autofill`)**: SQLCipher Room database, DataStore non-secret metadata, `.vmvault` v2 portable backup engine, universal CSV/JSON importer & exporter, Google Drive REST v3 + WorkManager worker, `AutofillService`, and Android 14+ `CredentialProviderService` (FIDO2 Passkeys).

---

## Security Architecture

1. **Master Password**: Never stored in plaintext, never logged, and never transmitted.
2. **Key Hierarchy**:
   - `Master Password + Argon2id(salt, memory, iterations, parallelism)` → **KEK**
   - `KEK` wraps a random 256-bit **DEK** via **AES-256-GCM**.
   - `DEK` wraps the random **SQLCipher DB passphrase** and encrypts every sensitive item payload with item-bound AAD.
   - Optional **Android Keystore** AES-256-GCM key wraps the DEK for `BIOMETRIC_STRONG` unlock; device reboot or enrollment changes require Master Password verification.
   - Optional **Quick PIN** wraps the DEK via a separate Argon2id salt/AAD and auto-wipes after 10 failed unlock attempts.
3. **Android OS Backup Exclusion**: `android:allowBackup="false"` and explicit `backup_rules.xml` / `data_extraction_rules.xml` exclusions prevent OS cloud extraction of local database files.

---

## Backup & Google Drive Setup

- **Local Encrypted Backup**: Works out-of-the-box offline via **Settings → Backup & Portability → Export / Restore**.
- **Google Drive Encrypted Backup**: Uses the least-privilege `https://www.googleapis.com/auth/drive.appdata` OAuth scope. To enable Drive OAuth in your own build:
  1. Create a Google Cloud project and enable the **Google Drive API**.
  2. Configure an **Android OAuth 2.0 Client ID** matching the `applicationId` configured in `app/build.gradle.kts` and your signing certificate's SHA-1 fingerprint.
  3. Never commit private OAuth client secrets or keystores to version control.

---

## Build Instructions

```bash
# Build debug APK
./gradlew :app:assembleDebug

# Run local unit and Robolectric tests
./gradlew :app:testDebugUnitTest
```

---

## Known Limitations

- `FLAG_SECURE` (when enabled) prevents standard Android screenshots and screen recordings, but cannot block external physical cameras or privileged hardware capture.
- Android Autofill and Passkey Provider require one-time activation in **Android Settings → Passwords, passkeys & autofill** (and enabling *"Autofill using another service"* inside Chrome if Chrome is your primary browser).
- Google Drive backup requires configuring an Android OAuth 2.0 client ID for your signing key in Google Cloud Console.

---

## License

VaultMint is released under the [Apache License 2.0](LICENSE).
