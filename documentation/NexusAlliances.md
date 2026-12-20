# NexusAlliances

Relations between guilds and towns: neutral, allied, at war, or under a truce. Needs NexusCore and NexusMenus; it talks to NexusGuilds and NexusTowns when they are installed (each registers itself as a source of "organisations").

- `/alliance` opens the diplomacy menu (aliases `/ally`, `/diplomacy`). The emerald starts a new relation: pick a guild or town, then ask for an alliance, declare war, offer a truce, answer a request, or end the alliance. War and ending an alliance ask for confirmation.
- Commands: `list`, `ally <name>`, `accept`, `deny`, `withdraw`, `break <name>`, `war <name>`, `truce <name>`, `accept-truce <name>`.
- Who may act: guild leaders and officers, town mayors and assistants.
- Rules (config): `max-allies` (3), `request-expire-hours` (48), `truce-hours` (24), `min-war-minutes` (10 before a truce can be offered). War can only be declared on a neutral party; an alliance has to be ended first. Allies cannot hurt each other (`protect-allies`).
- A disbanded guild or town loses its relations. Plugins listen to `RelationChangedEvent`.

Known limits: the damage protection only stops player-to-player hits; it does not touch claims, whose own PvP flag still applies on town land (a war does not switch it on). Relations are cached per server and are not pushed to other servers live.
Permissions: `nexusalliances.use` (true), `nexusalliances.admin` (op).
