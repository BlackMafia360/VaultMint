# Security Policy

## Reporting a Vulnerability

We take VaultMint's cryptographic and platform security seriously. If you discover a security vulnerability, please **do not** open a public GitHub issue with exploit details.

Instead, report it responsibly:

1. Contact the maintainers privately via the repository's private security advisory channel.
2. Provide a clear description, affected components, reproduction steps, and potential impact.
3. Allow reasonable time for investigation, patch verification, and coordinated disclosure before public announcement.

## Security Design Principles

- VaultMint never implements custom cryptographic primitives; it relies on Argon2id (Bouncy Castle), AES-256-GCM (JCA), Android Keystore, and SQLCipher.
- Master Passwords, raw DEKs, and TOTP secrets must never be logged or persisted in plaintext.
- Please note that VaultMint has not yet undergone an independent third-party security audit.
