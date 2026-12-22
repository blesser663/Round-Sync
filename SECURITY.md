# Security Policy

The original project lists [security@felixnuesse.de](mailto:security@felixnuesse.de)
for private reports. Identify this fork and the affected revision when reporting.
Avoid public issue descriptions that include sensitive details. Use a minimal
reproduction with test accounts. Omit tokens, passwords, configuration files,
backups, account identifiers and private paths. Allow time for a response.

This is a community project without 24/7 operations or formal security review. While we try to make the app as secure as possible, we cannot offer any guarantees. Do not rely on the encryption for your safety.

## Supported Versions

We only support the latest release version. Of course, we still like to hear about vulnerabilities in pre-release versions and older still-in-use versions.

## Security Model
Since the app is a file browser with the keys to your cloud storage as well as local storage, we consider anything a security issue that...
- allows unauthorized access to oauth tokens, passwords and other secrets,
- allows unintended read/write access to cloud content,
- allows access to private app storage, code or otherwise compromises the functionality.


The app relies on the platform for protecting its private directories and executables. We therefore explicitly do not support rooted devices or devices with unpatched vulnerabilities. If it is technically feasible to add mitigations against platform vulnerabilities, we will consider it.

## Transfer data and access

The [Tasks review](docs/architecture-migration.md#scope-of-manual-approval)
stores the task title, remote name, paths, options and a digest of filter rules
in WorkManager input. Recovery state is kept in private preferences. Treat
diagnostics and screenshots as sensitive even when they contain no passwords.

An approval covers saved task settings. It cannot authenticate a remote account
or limit other [Android entry points](docs/android-boundaries.md). Shortcuts and
external automation retain access to saved tasks. Complete or cancel pending
work before changing a remote's host or account.

## Current state of security
_While we do not consider those things security vulnerabilities, they are on our "security" todo list for new/improved protections._
- The rclone configuration file is stored without additional encryption in app-private storage ([issue](https://github.com/x0b/rcx/issues/12)).
- Some operations may use your flash storage as temporary storage location, if they are too large for app-internal storage. Depending on your Android version, those files may temporarily be available to other apps that you have granted external storage or storage manager permissions.
- Round Sync exposes a DocumentsProvider through Android's Storage Access Framework.
  Review the file or folder you select before granting another app access. See the
  [Android entry points](docs/android-boundaries.md) for details about grants and automation.
