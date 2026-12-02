# Privacy Policy — VaultMint

VaultMint is built on a strict **privacy-first, offline-first** architecture:

- **Zero VaultMint Servers**: VaultMint operates completely locally on your device. There are no VaultMint user accounts, remote master password checks, or proprietary cloud backends.
- **Zero Analytics or Advertising**: VaultMint includes no analytics SDKs, ad networks, or behavioral telemetry.
- **Local Permissions**:
  - `CAMERA`: Used strictly on-device when scanning 2FA QR codes; frames are processed locally via ML Kit and never transmitted.
  - `USE_BIOMETRIC`: Used solely with Android Keystore to unwrap your local vault key on-device.
  - `INTERNET` / `ACCESS_NETWORK_STATE`: Used only if you explicitly connect Google Drive to upload or restore encrypted `.vmvault` backups.
- **Google Drive Backups**: Only encrypted `.vmvault` blobs (encrypted with Argon2id + AES-256-GCM) are uploaded to your Google Drive `appDataFolder`.
