# Security Policy

## Reporting a Vulnerability

Vulcan (`dev.vulcanlauncher`) has no `INTERNET` permission, no network stack, and zero third-party runtime libraries. If you discover a security or privacy issue — such as a backup import parsing bug, an unintended permission or file exposure, or a vulnerability in Vulcan Designer — please report it privately before disclosing publicly.

- **Email:** krishnanunnir97@gmail.com
- **GitHub Private Vulnerability Reporting:** Use the **Security → Advisories → Report a vulnerability** tab on this repository if enabled.

Please include steps to reproduce, the Vulcan version (or commit SHA), and Android version.

## Verifying Release APKs

- **No `INTERNET` permission:** Verify any release APK with `aapt2 dump permissions vulcan-launcher.apk`.
- **Signing key SHA-256 fingerprint (GitHub Releases / Obtainium):** `da454f94a59d15cb8b6119483d05cfb971a2c61c8695ba5f53f80b7c9fcaa555`.
- **Reproducible builds:** F-Droid builds directly from the tagged public source on GitHub.
