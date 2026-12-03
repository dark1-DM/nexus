# Bedrock tests

A scripted Bedrock client ([bedrock-protocol](https://github.com/PrismarineJS/bedrock-protocol)) joins the test server
through Geyser + Floodgate and uses Nexus the way a Bedrock player does.

| File | What it is |
|---|---|
| `blib.js` | The client: chest menus arrive as Bedrock containers, clicks go out as item stack requests (Geyser turns them into Java clicks), chat, Floodgate forms (buttons, yes/no, text field). |
| `b1.js` | The suite (58 checks): join, every player menu as a chest, buying/selling/teleporting/claiming with left clicks only, chat prompts, then the same menus as native Bedrock forms (`bedrock.forms: true` in NexusMenus). |
| `flow.js` | Manual explorer: `node flow.js open:shop "click:/Building/" dump say:hello cmd:balance inv`. |
| `wait-gone.sh` | Waits until a crashed run's session has left the server. |

## Setup

1. Test server plugins: `Geyser-Spigot` with `auth-type: floodgate` in `plugins/Geyser-Spigot/config.yml`, and
   `floodgate` (Spigot build from download.geysermc.org).
2. Geyser has to reach `client.discovery.minecraft-services.net` and `authorization.franchise.minecraft-services.net`,
   even for offline test logins.
3. `npm install` here. The RakNet backend (`raknet-native`) is compiled with cmake-js; if its header download fails
   behind a proxy, put the Node headers in `~/.cmake-js/node-x64/<version>` and run `npx cmake-js compile` in
   `node_modules/raknet-native`.
4. Run: `../ingame/reset.sh && node b1.js` (results in `results-bedrock.json`).

## Notes

- Floodgate gives Bedrock players a name prefix (default `.`), so the bot is `.BedTester` in game. The suite checks
  that Nexus commands work with that name.
- Offline Bedrock clients have no Xbox id, so Floodgate gives every one of them the same UUID: run one client at a time.
- Geyser shows a 4- or 5-row chest as a 6-row Bedrock chest with "Unusable inventory space" in the extra slots. That is
  Geyser's normal behaviour, not a Nexus item.
