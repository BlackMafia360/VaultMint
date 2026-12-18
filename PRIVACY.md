# Privacy Policy — VaultMint

VaultMint is built on a strict **privacy-first, offline-first** architecture:

- **Zero VaultMint Servers**: VaultMint operates completely locally on your device. There are no VaultMint user accounts, remote master password checks, or proprietary cloud backends.
- **Zero VaultMint Analytics or Advertising**: VaultMint includes no ad networks, crash trackers, or behavioral analytics SDKs.
- **Local Permissions & Third-Party Disclosure**:
  - `CAMERA`: Used strictly on-device when scanning 2FA QR codes. QR code decoding runs locally via Google ML Kit Barcode Scanning (`mlkit-barcode-scanning`), so camera frames and 2FA secrets never leave your device. Per Google ML Kit's SDK behavior, the Google ML Kit library itself may send minimal anonymized device/usage diagnostics to Google.
  - `USE_BIOMETRIC`: Used solely with Android Keystore to unwrap your local vault key on-device.
  - `INTERNET` / `ACCESS_NETWORK_STATE`: Used only if you explicitly connect Google Drive to upload/restore encrypted `.vmvault` backups, or when you manually trigger an optional k-anonymity password breach check.
- **Optional Breach Check (k-Anonymity)**: When manually triggered in the Security Audit Center, only the first 5 characters of a password's SHA-1 hash prefix are sent to the Have I Been Pwned range API—your passwords and full hashes never leave your device.
- **Google Drive Backups**: Only encrypted `.vmvault` blobs (encrypted with Argon2id + AES-256-GCM) are uploaded to your Google Drive `appDataFolder`.
