# Contributing to VaultMint

Thank you for helping improve VaultMint!

## Guidelines

1. **Follow Security Rules**: Never log secrets, never hardcode credentials, and never introduce custom cryptographic algorithms.
2. **Synthetic Test Data Only**: Use clearly synthetic values in all unit and Robolectric tests.
3. **Verify Locally**: Ensure the project compiles and all tests pass before opening a pull request:
   ```bash
   gradle :app:testDebugUnitTest
   gradle :app:assembleDebug
   ```
4. **Licensing**: By contributing, you agree that your contributions will be licensed under the Apache License 2.0.
