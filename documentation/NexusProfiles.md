# NexusProfiles

`/profile [player]` opens a profile menu: head with the chosen title and badge, stats (playtime, first join, last seen, friends, achievements), bio and a showcase of up to 3 items. Profiles owns only the bio, privacy and showcase. Title and badge come from NexusAchievements, friends from NexusFriends, playtime and dates from NexusCore. Both optional plugins may be missing; their lines then show "n/a".

## Privacy
`/profile privacy public|friends|private`. Friends-only needs NexusFriends. The owner always sees their own; `nexusprofiles.bypass` (staff) sees all. Anyone the owner blocked (NexusFriends block list) cannot open the profile at all.

## Bio
`/profile bio <text|clear>`. Plain text only: tags like `<red>` and colour codes are removed, control characters dropped, whitespace collapsed, length capped (`bio-max-length`, default 100).

## Showcase
`/profile showcase add` copies one piece of the item in your hand (kept as it is, including enchantments and names); `remove <n>`, `clear`. Slots: `showcase-slots` (0-5, default 3).

## Permissions
`nexusprofiles.use` (default true), `nexusprofiles.bypass`, `nexusprofiles.admin.reload`.

## API
`ProfileService.view(viewer, uuid, name)` returns what that viewer may see (also for offline players).
