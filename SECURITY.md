# Security policy

## Supported versions

| Version | Supported |
|---|---|
| 2.0.x | yes |
| 1.x (the first 21 plugins, before the 2.0 line) | no |

2.0.0 is a release candidate until it is tagged. Fixes go into the 2.0 line only.

## Reporting a vulnerability

Please do not open a public issue for a security problem.

Use GitHub's private vulnerability reporting: open the **Security** tab of this repository and choose **Report a vulnerability**. Describe what you found, which module and version it affects, and the steps to reproduce it. Logs and a minimal config help.

I will answer within a week. If the report is valid, the fix goes into a patch release and the report is credited in the changelog unless you ask to stay anonymous.

Reports I treat as security problems: ways to duplicate or destroy money or items, to act as another player, to read or change data without the permission, to run commands or code from player input, and to forge or replay messages between servers.

## What to configure on a server

- **NexusNetwork** does not start without `security.secret` of 32 or more characters, identical on every server. The secret signs every message between servers (HMAC-SHA256); unsigned, forged, replayed and out-of-date messages are dropped. With a shared MySQL or MariaDB database signing is always on. Keep the secret out of version control and out of screenshots.
- **Database credentials** are stored in plain text in the plugin configs. Give the Nexus database user rights on its own database only, and keep `plugins/` unreadable for other accounts.
- **Discord webhook URLs** (NexusDiscord) work as passwords: anyone with the URL can post to the channel. They are not written to the log by the plugin. Rotate a webhook if it leaks.
- **NexusAntiExploit** limits command speed (12 commands in 5 seconds by default, then a kick). Raising the limit for scripted clients on a test server is fine; do not do that on a public server.
- **Back up the database before an upgrade.** Migrations run on first start and there is no automatic downgrade.
- Use the JARs of one release together. Mixing builds from different Core API versions is not supported.

## Not covered

- The Geyser, Floodgate, ViaVersion, ViaBackwards and ViaRewind forks keep their own upstream projects' security process. Problems in those belong with their upstreams unless they come from a Nexus change.
- Third-party plugins that Nexus integrates with (Vault, LuckPerms, WorldGuard and others).
- Servers that run a version of Paper other than the one named in the README.

The release notes in `documentation/RELEASE.md` list what was and was not tested, including security-relevant gaps.
