# Contributing to Round Sync

Base your changes on [`master`](https://github.com/blesser663/Round-Sync/tree/master) using a
short-lived feature branch.
The [README](README.md#build) covers the toolchain and build commands.

## Reporting a bug

For a fix, open a
[pull request](https://github.com/blesser663/Round-Sync/pulls) against `master`.
For a regression in a specific change, leave a comment on the relevant commit or pull request.

Include the commit or app version, Android version, device model and storage provider. Describe
what you did, what you expected and what happened. Use a small test folder and sample files
when reproducing sync problems. If the same operation fails in standalone rclone, the
[rclone forum](https://forum.rclone.org/) can help isolate the provider issue.

Never post an exported configuration, backup archive or unedited log. Share only the relevant
lines after removing credentials, tokens, private paths and account identifiers. Follow the
[security policy](SECURITY.md) for sensitive reports.

## Developing

1. Keep each pull request focused on one behavior. Explain user-visible changes and any
   compatibility impact on existing tasks, backups or storage permissions.
2. Add a regression test for a fix. Run the [relevant checks](README.md#testing-and-quality-checks)
   and say which passed, which failed and which you could not run.
3. For UI changes, include screenshots and the device or emulator configuration. Check
   large text and dark mode. Use a disposable emulator for [Maestro](.maestro/smoke.yaml).
4. For native changes, review the app and rclone together. Preserve both app flavors and
   verify that each supported ABI packages the executable.

### Changes to transfers

Include the launch path in the reproduction. Starting from Tasks opens a review.
An existing shortcut or trigger can run without it. For changes to approval,
use the [focused checks](docs/testing.md#manual-transfer-review) and test a
change between confirmation and execution. Capture both what ran and what stayed
untouched. Use synthetic paths and accounts.

## Localizing Round Sync

Check all [default resource files](app/src/main/res/values/), including the separate
strings for tasks, accessibility and other screens. Add translations in the matching
`app/src/main/res/values-<locale>/` directory. Preserve resource names, formatting
placeholders, array order and plural quantities. Skip entries marked `translatable="false"`.

Verify the screen in the target locale with both normal and large text. For transfer
directions, check the source, destination, SFTP path base, follow-up and deletion warnings together. Run Android
lint for both flavors using the [testing guide](docs/testing.md#focused-checks).

## Requesting a new feature

Describe the workflow you want to improve, an example of the current limitation and the expected
result. For provider-specific behavior, check [rclone support](https://rclone.org/overview/)
first. Include that context in your proposed change.
