# NexusNotifications

One place for messages to players, online or offline. Requires NexusCore (API 10) and NexusMenus. Commands: `/notifications` (inbox) and settings.

`NotificationService.notify(player, category, template, values[, priority])` returns DELIVERED, QUEUED (player offline), INBOX_ONLY, SUPPRESSED (do-not-disturb, quiet hours, rate limit, disabled category) or UNKNOWN_CATEGORY. Values are escaped, so player names cannot inject formatting. Equal notifications are coalesced; offline queues are capped; on join the player gets the messages or a summary. Tables `notifications`, `notifications_prefs`. Capability `notifications.send`.

Not built: advancement toasts, Discord DM and Mail channels, live cross-server push.
