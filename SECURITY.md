# Security Policy

## Reporting a Vulnerability
Please report security issues privately through GitHub Security Advisories at:
https://github.com/jatinrahinj2006-boop/brivexa/security/advisories

Do not open public issues with active exploit details for pairing, authentication, privilege escalation, or packet parsing vulnerabilities.

## Security Architecture Commitments
- **Local-First Authentication**: LAN input receivers never accept unauthenticated UDP or TCP packets. Pairing requires explicit desktop approval and establishes encrypted sessions (X25519 key agreement + Ed25519 device identity + ChaCha20-Poly1305 AEAD).
- **Least Privilege**: The desktop dashboard and `brivexa-agent` run as standard unprivileged user-session processes. Driver/permission setup is isolated to explicit, user-consented helper invocations.
- **Fail-Safe Input Neutralization**: Disconnects, timeouts, malformed packets, and agent restarts neutralize held buttons and center axes before output adapters are torn down.
- **Data-Only Configurations**: Controller layouts and game/emulator profiles are strictly schema-validated JSON data and never execute embedded code.
- **No Secret Logging**: Pairing OTPs, private keys, and session keys are never written to logs or exported diagnostic reports.
