# Security policy

## Report a vulnerability privately

Email [autonion.automationcompanion@gmail.com](mailto:autonion.automationcompanion@gmail.com?subject=%5BSecurity%5D%20Autonion%20Android) with **[Security] Autonion Android** in the subject. A short description is enough to start. If you are unsure whether a bug has security implications, please report it privately.

**Keep vulnerability details out of public issues, discussions and pull requests.** Please coordinate disclosure with the maintainer before publishing reproduction steps or a fix.

## What to report

This policy covers the Automation Companion Android app and its interactions with paired devices, browser extensions and AI services. Please report behavior like the following.

- An automation performs an action without the user's approval or continues after the user stops it.
- Screen capture or Accessibility exposes content from an excluded app.
- An unpaired computer can issue commands or receive clipboard data.
- A log, backup, exported flow or AI request exposes credentials or unexpected private content.

For an issue involving multiple components, identify which ones were connected and where you observed the problem. For ordinary bugs, use the [contribution guide](CONTRIBUTING.md). For personal data requests, see the [privacy policy](PRIVACY_POLICY.md#contact-the-developer).

## What to include

1. **Describe the impact.** What could someone see, change or trigger? What access would they need?
2. **Identify your setup.** Include the app version or commit, Android version and device model. Add the Agent or extension version and AI mode if relevant.
3. **Explain how to reproduce the issue.** List the permissions, pairing status and steps needed. Explain what you expected and what happened.
4. **Redact any evidence.** If a log or screenshot helps, share only the relevant part and use sample data.

Test only on devices, accounts and networks you own or have permission to use. Stop if you encounter someone else's data. Do not send live API keys, passwords, pairing PINs, session tokens, private clipboard contents or full backups. If sensitive evidence is necessary, describe it first and ask how to share it.

## Affected versions and follow-up

If you can safely confirm the issue on the latest release or on `master`, include that result. If you found it on an older version, report the version you tested even if you cannot retest. Please send updates in the same email thread so the maintainer can connect them to the original report.
