# NexusRelationships

One partner per player. A couple shares a home, can teleport to each other and earns a small reward for time spent together.

## What it does
- Only friends (NexusFriends) can propose, and not when either side blocked the other. A proposal needs the other player online, has an expiry and a decline cooldown. Accepting creates the link in one transaction. The `rel_members` primary key makes a second partner impossible even when two proposals are accepted at the same moment.
- Either partner can end it with `/partner divorce`. A persistent cooldown (`divorce-cooldown-days`) stops a quick new proposal, and the shared home is unshared.
- `/partner sethome <home>` shares one of your NexusHomes with your partner; `/partner home` goes there. Without NexusHomes this part is off.
- `/partner tp` goes to the partner through the teleport service (warm-up, safety, combat block). The partner can switch teleports off with `/partner toggle`. There is a cooldown.
- Time together: partners within `perks.radius` blocks of each other for `perks.minutes-together` minutes get the reward bundle, up to `perks.daily-cap` payments a day, only after the link is `perks.min-age-hours` old and not when both connect from the same address.
- `/partner kiss` plays particles when you stand close.

## Commands
`/partner` (menu), `propose <friend>`, `accept <player>`, `deny <player>`, `proposals`, `divorce`, `home`, `sethome <home>`, `tp`, `kiss`, `toggle`, `info`, `reload`. Aliases `/marry`, `/couple`.

## Permissions
`nexusrelationships.use` (default true), `nexusrelationships.bypass.cooldown`, `nexusrelationships.bypass.delay` (op), `nexusrelationships.admin` (op).

## Not built
A shared bank account (optional in the plan), ceremonies, titles in chat.
