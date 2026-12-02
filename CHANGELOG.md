# Changelog

## [1.0.0] - Initial Release

### Added
- Native Kotlin + Jetpack Compose Material 3 architecture with Dark, Light, and System themes.
- Argon2id key derivation, AES-256-GCM authenticated encryption, and SQLCipher-encrypted Room database.
- Hardware-backed Android Keystore Biometric Unlock with reboot and enrollment invalidation checks.
- Seven vault categories: Passwords, 2FA Authenticator, Recovery Codes, API Keys & Tokens, Secure Notes, Wi-Fi & Network, and Personal Information.
- Offline RFC 6238 TOTP Authenticator with CameraX + ML Kit local QR scanner.
- `SecureRandom` password generator.
- Portable `.vmvault` encrypted backup export/import via Storage Access Framework and Google Drive `appDataFolder` integration via WorkManager.
- Optional Android Autofill Service with authentication gating.
- Secret visibility protection (`FLAG_SECURE`, masked defaults, re-authentication on reveal, timed sensitive clipboard clearing).
- Automated cryptographic, TOTP, repository, backup, and session security tests.
