# NexusChat

Channels, private messages, a chat filter and a Bedrock-safe chat format. Needs NexusCore and NexusMenus. NexusFriends (block list), NexusNetwork (shared channels) and NexusModeration (mutes) are optional.

## Channels
Defined in `config.yml` under `channels`. Each has `label`, `format` (MiniMessage with `<player>`, `<message>`, `<channel>`), `permission`, `radius` (blocks, 0 = everywhere), `network` (share with other servers). Default: `global`, `local` (100 blocks), `staff`.
Other plugins can add channels at runtime: `ChatService.register(new ChatChannel(id, label, format, permission, radius, network, auto, staff, sender -> members))`. Guilds, Party and Towns use this so they do not format chat themselves.

## Who hears a message
The sender always. Everybody else only if they may use the channel, did not hide it (`/channel mute <id>`), are in range, and have not blocked the sender (NexusFriends block list). Moderation mutes cancel the message first and Chat leaves cancelled messages alone.

## Commands
`/channel [id|list|mute <id>|reload]` (`/ch`), `/msg <player> <text>` (`/tell`, `/w`), `/reply <text>` (`/r`), `/ignore <player>` (adds to the shared block list), `/socialspy`.

## Filter
Banned words (censor or drop the message), caps, repeats within N seconds, links (permission `nexuschat.links`). `nexuschat.bypass` skips all of it. Message text is always plain: MiniMessage tags typed by players are shown as text; `&` colours only with `nexuschat.color`.

## Bedrock
Bedrock players (detected through NexusCore) get each line as plain 16-colour legacy text: no hex, gradients, hover or click. Unit tests mark a profile as Bedrock; this has not been checked with a real Bedrock client.

## Permissions
`nexuschat.use`, `nexuschat.whisper`, `nexuschat.color`, `nexuschat.links`, `nexuschat.bypass`, `nexuschat.spy`, `nexuschat.staff`, `nexuschat.admin.reload`.

## Network
Channels with `network: true` are sent on the bus channel `chat.channel` and shown on the other servers to everybody who may use the channel and has not blocked the sender.
