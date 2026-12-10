# NexusNetwork

Multi-server layer over the shared Nexus database: server registry, signed message bus, global locks, player presence, transfers and maintenance mode. Requires NexusCore (API 10) and NexusMenus. Command: `/network` (aliases `/net`, `/servers`).

## Needs
- NexusCore on **MySQL/MariaDB** (`database.type: mysql`). On SQLite a server only sees itself (a warning is logged).
- The same `security.secret` on every server. Messages carry an HMAC-SHA256 signature; unsigned, forged, replayed or out-of-date messages are dropped and counted. An empty secret works for one server only and logs a warning.
- Transfers need `accepts-transfers=true` in `server.properties` of the target and `server.connect-host` set in config.yml.

## Commands
`list`, `info <server>`, `find <player>`, `transfer <server> [player]`, `broadcast <text>`, `maintenance <on|off> [server]`, `locks`, `unlock <name>`, `reload`.

## Permissions
`nexusnetwork.use` (default true), `.transfer`, `.transfer.others`, `.broadcast`, `.maintenance`, `.maintenance.bypass`, `.locks`, `.find`, `.reload` (all op), `nexusnetwork.admin` (all of them).

## API for other plugins
`getServer().getServicesManager().load(NetworkService.class)`: `publish`, `request`, `subscribe`, `lock`/`unlock`/`runOnce`, `find`, `transfer`, `servers`, `setMaintenance`. Capabilities `network.bus` and `network.locks` are announced.

## Not built
Redis and proxy transports (the bus is the database), and the web panel agent.

## Tables
`network_servers`, `network_messages`, `network_locks`, `network_presence`, `network_transfers`.
