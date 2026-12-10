# NexusSeasons

A shared calendar of seasons. Requires NexusCore (API 10) and NexusMenus. Command: `/season`.

Real-time mode shares one epoch through the database so all servers agree; world-time mode follows the world's day count. Default seasons: spring, summer, autumn, winter, 7 days each, each with modifiers (for example rain bias). Changes fire `SeasonChangeEvent`. Placeholders `seasons.*`. NexusLoot conditions can use the season id.

Commands: `/season` (menu), `set`, `skip`, `info`, `reload`.
