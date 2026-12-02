# VaultMint

**Your Secrets. One Secure Vault.**

VaultMint is a lightweight, privacy-first native Android password manager and TOTP authenticator built with Kotlin, Jetpack Compose, and Material 3. It combines the clean simplicity of an offline authenticator with essential personal vault capabilities—without proprietary servers, ads, telemetry, or enterprise bloat.

---

## Features

- **Seven Encrypted Vault Categories**
  - Passwords & Accounts
  - 2FA Authenticator (RFC 6238 TOTP)
  - Recovery Codes (with used/unused tracking)
  - API Keys & Tokens (never exposed in list views)
  - Secure Notes
  - Wi-Fi & Network Credentials
  - Personal Information
- **Maximum Local Security Architecture**
  - **Argon2id** key derivation with validated, versioned parameters
  - **AES-256-GCM** authenticated encryption with unique 96-bit nonces and Associated Authenticated Data (AAD)
  - **SQLCipher** full-database encryption for Android Room
  - **Android Keystore** hardware-backed biometric unlock (`BiometricPrompt`, invalidated on biometric enrollment changes and gated by Master Password after reboot)
- **Secret Visibility & Session Protection**
  - All secrets hidden by default behind an eye-icon reveal toggle with optional re-authentication
  - Auto-hiding revealed secrets when navigating away
  - Timed clipboard auto-clearing with `EXTRA_IS_SENSITIVE` flagging
  - `FLAG_SECURE` screen capture protection on sensitive screens
  - Configurable inactivity auto-lock and lock-on-background
- **Integrated TOTP Authenticator & Local QR Scanner**
  - RFC 6238 compliant (`SHA1`, `SHA256`, `SHA512`, custom digits/period)
  - `otpauth://` URI parsing and local CameraX + ML Kit QR scanning
  - 100% offline OTP generation
- **Cryptographic Password Generator**
  - Powered by `java.security.SecureRandom` with Fisher-Yates shuffling
- **Portable Encrypted Backups & Google Drive Integration**
  - Self-contained `.vmvault` encrypted format (Argon2id + AES-256-GCM), recoverable on any new device using only your Master Password
  - Local Storage Access Framework (SAF) export and user-confirmed restore preview
  - Google Drive `appDataFolder` backup integration via `AuthorizationClient` and `WorkManager`
- **Optional Android Autofill Service**
  - Matches saved accounts by web domain or app package after authentication
- **Themes**
  - Dark Mode, Light Mode, and Follow System

---

## Screenshots

- *Placeholder: Onboarding & Master Password Setup*
- *Placeholder: Home Security Overview Dashboard*
- *Placeholder: 7-Category Encrypted Vault & Search*
- *Placeholder: Live TOTP Authenticator & QR Scanner*
- *Placeholder: Settings, Encrypted Backup & Autofill*

---

## Architecture Overview

VaultMint follows **MVVM** and clean separation of concerns:

- **UI Layer (`features/*`, `ui/*`, `navigation/*`)**: Jetpack Compose + Material 3 screens, adaptive `NavigationBar`/`NavigationRail`, `FLAG_SECURE` enforcement.
- **Domain & Security Layer (`core/crypto`, `core/biometric`, `core/security`, `domain/repository`)**: Argon2id KDF, AES-256-GCM AEAD, Keystore biometric DEK wrapping, session key zeroization, clipboard protection.
- **Data & Integration Layer (`core/database`, `core/backup`, `data/*`, `features/autofill`)**: SQLCipher Room database, DataStore non-secret metadata, `.vmvault` portable backup engine, Google Drive REST v3 + WorkManager worker, and `AutofillService`.

---

## Security Architecture

1. **Master Password**: Never stored in plaintext, never logged, and never transmitted.
2. **Key Hierarchy**:
   - `Master Password + Argon2id(salt, memory, iterations, parallelism)` → **KEK**
   - `KEK` wraps a random 256-bit **DEK** via **AES-256-GCM**.
   - `DEK` wraps the random **SQLCipher DB passphrase** and encrypts every sensitive item payload with item-bound AAD.
   - Optional **Android Keystore** AES-256-GCM key wraps the DEK for `BIOMETRIC_STRONG` unlock; device reboot or enrollment changes require Master Password verification.
3. **Android OS Backup Exclusion**: `android:allowBackup="false"` and explicit `backup_rules.xml` / `data_extraction_rules.xml` exclusions prevent OS cloud extraction of local database files.

---

## Backup & Google Drive Setup

- **Local Encrypted Backup**: Works out-of-the-box offline via **Settings → Backup & Portability → Export / Restore**.
- **Google Drive Encrypted Backup**: Uses the least-privilege `https://www.googleapis.com/auth/drive.appdata` OAuth scope. To enable Drive OAuth in your own build:
  1. Create a Google Cloud project and enable the **Google Drive API**.
  2. Configure an **Android OAuth 2.0 Client ID** matching `applicationId` (`com.aistudio.vaultmint.qxmvkp`) and your signing certificate's SHA-1 fingerprint.
  3. Never commit private OAuth client secrets or keystores to version control.

---

## Build Instructions

```bash
# Build debug APK
gradle :app:assembleDebug

# Run local unit and Robolectric tests
gradle :app:testDebugUnitTest
```

---

## Known Limitations

- `FLAG_SECURE` prevents standard Android screenshots and screen recordings, but cannot block external physical cameras or privileged hardware capture.
- Android Autofill requires manual activation in **Android Settings → Passwords & autofill**.
- Google Drive backup requires configuring an Android OAuth 2.0 client ID for your signing key in Google Cloud Console.
- VaultMint has not yet undergone an independent third-party security audit; treat pre-audit builds accordingly.

---

## License

VaultMint is released under the [Apache License 2.0](LICENSE).
