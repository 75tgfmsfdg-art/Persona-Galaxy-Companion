# Persona Galaxy Companion

A native Android companion client for owner-paired access to a self-hosted Persona server. It is designed for the Galaxy S7 Verizon SM-G930V on its existing Android 8 system; it does not root the phone, unlock the bootloader, flash firmware, or bypass Android protections.

## Features in this source snapshot

- Owner-approved one-time pairing, authenticated HTTPS, saved chat sessions, and message-scoped cloud approval.
- Keystore-protected device token released after fingerprint authentication, with a three-minute idle lock.
- Restricted QR pairing that accepts only the configured HTTPS server origin and `/mobile` path; camera permission is requested only when the owner starts scanning.
- Read-only network diagnostics. No shell, SMS, contacts, broad storage access, network ADB, or unattended remote command execution.

## Build requirements

- JDK 17
- Android SDK Platform 36
- Android Build Tools 36.0.0
- Gradle 8.13 and Android Gradle Plugin 8.13.2 (wrapper included)
- Android 8/API 26 or newer for the device application

Set `JAVA_HOME` and `ANDROID_HOME`, then build a debug APK:

Windows:

```powershell
.\gradlew.bat :app:assembleDebug
```

Linux/macOS:

```sh
./gradlew :app:assembleDebug
```

The generated APK is under `app/build/outputs/apk/debug/`. Debug builds are for development only. Use a private, separately managed release key for distribution; never commit signing keys or the resulting APK.

## Pairing and setup

1. Run Persona on a trusted server and configure its valid HTTPS origin.
2. Install the debug build on an owner-controlled Android device.
3. Create a short-lived pairing code in the desktop owner UI, scan the displayed QR or enter the code, and approve the request on the server.
4. Complete fingerprint confirmation on the phone. Revoke the device in the owner UI if it is lost.
5. Test on a tailnet or another private network before using it away from home. Do not expose a development server or pair to an untrusted device.

The app requires a compatible Persona backend. It does not include one-time pairing credentials, server certificates, private keys, owner tokens, or an endpoint bound to a specific household.

## ROM/device status

The app is the supported route while a safe custom-ROM path for this exact Verizon variant and bootloader revision remains unverified. Do not substitute another Galaxy S7 variant's recovery or firmware. Preserve the stock recovery path and verify model, bootloader revision, signatures, and rollback method before any device write.

## License

MIT; see `LICENSE`. Android SDK, Gradle, and other dependencies retain their upstream licenses.

## Project updates

Routine verified updates follow the [shared project publishing and improvement policy](https://github.com/75tgfmsfdg-art/Persona-Independent-AI/blob/main/docs/PROJECT-PUBLISHING-POLICY.md).
