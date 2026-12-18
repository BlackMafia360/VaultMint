# Security Policy

## Reporting a Vulnerability

We take VaultMint's cryptographic and platform security seriously. If you discover a security vulnerability, please **do not** open a public GitHub issue with exploit details.

Instead, report responsibly:

1. Contact the maintainers privately via the repository's private security advisory channel.
2. Provide a clear description, affected components, reproduction steps, and potential impact.
3. Allow reasonable time for investigation, patch verification, and coordinated disclosure before public announcement.

## Security Design Principles

- VaultMint never implements custom cryptographic primitives; it relies on Argon2id (Bouncy Castle), AES-256-GCM (JCA), Android Keystore, ECDSA P-256 FIDO2 Passkeys, and SQLCipher.
- Master Passwords, Quick PINs, raw DEKs, session cookies, and TOTP secrets must never be logged or persisted in plaintext.
- Autofill and Passkey requests enforce package certificate verification (`SHA-256`) before exposing domain-matched credentials.
