# NexusInstances

Temporary worlds from templates for dungeons, trials and minigames. Requires NexusCore (API 10) and NexusMenus. Command: `/instance` (aliases `/inst`, `/instances`).

## How it works
- A template (templates.yml) is generated (`void`, `flat`, `normal`) or copied from `plugins/NexusInstances/templates/<folder>` (a world folder; `uid.dat` and `session.lock` are never copied).
- Copying runs on background threads. **Loading the world is the expensive part (roughly 0.5-1 s on the main thread, measured in Stage 0), so at most one world is loaded per `budget.create-interval-ticks`** (default 40).
- `limits.max-active` instances may run; more requests wait in a queue (`limits.queue-size`, `limits.join-wait-seconds`). A template with `pool-size` keeps spare worlds ready and hands one out instantly; spares never use the last slots.
- Each template sets pvp, mobs, time, storm, difficulty, game rules, spawn, player limit, lifetime and idle time.
- Entering saves where the player was; leaving, closing or a crash sends them back. If that place is gone they go to the fallback world.
- At start-up every folder named `<world-prefix><8 letters/digits>` in the world folder is deleted as an orphan, and open rows of this server are closed. Do not name your own worlds with that prefix.
- `limits.disk-quota-mb` bounds the total size of instance worlds.

## Commands and permissions
`list`, `templates`, `create <template> [players]`, `join <id>`, `leave`, `info <id>`, `close <id>`, `reload`. Permissions: `nexusinstances.use` (default), `.create`, `.join`, `.join.any`, `.close`, `.reload` (op), `nexusinstances.admin`.

## API
Service `InstanceManager`: `create(template, owner, allowed)` returns a future of `CreateResult`; `enter`, `leave`, `close`, `instanceOf`. Events: `InstanceCreatedEvent`, `InstanceClosedEvent` (reason: manual, empty, expired, shutdown, crash), `PlayerInstanceEvent`.

## Tables
`instances`, `instance_returns`.
