# Changelog

## [1.1.0] - Security Audit, Passkeys, Website Cookies & Autofill Enhancements

### Added
- **Twelve Encrypted Vault Categories**: Added Bank Cards, Crypto Wallets, Software Licenses, FIDO2 Passkeys, and Website Cookies alongside Passwords, 2FA Authenticator, Recovery Codes, API Keys & Tokens, Secure Notes, Wi-Fi, and Personal Info.
- **Website Cookies Vault**: Encrypted storage with auto-parsing for Cookie-Editor JSON, Netscape `cookies.txt`, and HTTP Cookie Headers, plus one-tap HTTP Cookie header copy.
- **FIDO2 Passkeys (Android 14+)**: Hardware-compatible EC P-256 `CredentialProviderService` for registering and authenticating passkeys offline.
- **Security Audit Center & Breach Check**: Comprehensive offline audit (weak, reused, old passwords, missing 2FA) plus optional Have I Been Pwned k-anonymity breach check.
- **Quick PIN Unlock & Quick Settings Lock Tile**: 4–8 digit Argon2id-wrapped Quick PIN with post-reboot Master Password gate and 10-attempt auto-wipe, plus a Quick Settings `Lock VaultMint` tile.
- **Password History & Custom Fields**: Stores up to 10 historical passwords per account with one-tap restore, plus customizable hidden/visible fields across categories.
- **Trash / Recycle Bin**: Soft delete with 30-day automatic purge, batch restore, and permanent delete controls.
- **Autofill Upgrades**: Chrome Compatibility Mode support, client-state tracking, trusted browser certificate pinning/approval, Auto-Copy 2FA Code on Autofill, linked apps/websites manager, and interactive post-submit save confirmation.
- **Portable CSV/JSON Export & Dynamic Material You**: Master-password-gated CSV/JSON export and Android 12+ dynamic wallpaper theming.

## [1.0.0] - Initial Release

### Added
- Native Kotlin + Jetpack Compose Material 3 architecture with Dark, Light, and System themes.
- Argon2id key derivation, AES-256-GCM authenticated encryption, and SQLCipher-encrypted Room database.
- Hardware-backed Android Keystore Biometric Unlock with reboot and enrollment invalidation checks.
- Offline RFC 6238 TOTP Authenticator with CameraX + ML Kit local QR scanner.
- `SecureRandom` password & Diceware passphrase generator.
- Portable `.vmvault` encrypted backup export/import via Storage Access Framework and Google Drive `appDataFolder` integration via WorkManager.
- Optional Android Autofill Service with authentication gating.
- Secret visibility protection (`FLAG_SECURE`, masked defaults, re-authentication on reveal, timed sensitive clipboard clearing).
- Automated cryptographic, TOTP, repository, backup, and session security tests.
