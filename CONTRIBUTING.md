# Contributing to Brivexa

Thank you for contributing to Brivexa!

## Engineering Rules
1. **Local-First Principle:** Never introduce mandatory cloud dependencies, telemetry without opt-in, or unauthenticated LAN input endpoints.
2. **Schema & Protocol Discipline:** Any change to the binary wire format or JSON layout/profile schemas must bump or document `schema_version` / `protocol_version` in `protocol/` with updated test vectors.
3. **Fail-Safe Guarantees:** Every input pipeline change must preserve disconnect, timeout, and rotation button-release safety.
4. **Honest Compatibility:** Do not add an emulator, OS, or driver to the compatibility matrix unless it has been tested reproducibly on that exact target.
5. **No Secrets in Git:** Never commit `.jks`, `.keystore`, passwords, or pairing tokens.

## Development Checks
- Rust core: `cd core && cargo test --workspace`
- Desktop UI: `cd desktop && npm test && npm run build`
- Android: `cd android && ./gradlew testDebugUnitTest`
