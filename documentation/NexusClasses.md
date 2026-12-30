# NexusClasses

Combat roles (Damage, Tank, Healer, Support) with levels, specialisations, loadouts of active abilities and balance tools. Four classes come with it: Warrior, Guardian, Cleric, Ranger, each with two specialisations (`classes.yml`, a content file).

## How it plays
`/class` opens the menu, `/class list` the picker. Choosing may cost money, is blocked in combat (with NexusCombat) and for origins marked incompatible, and can be repeated only after the switch cooldown (24 hours). Abilities stay locked for 20 seconds after a change. Class XP comes from the same progress events as Skills (role bonuses in `config.yml`). A specialisation is chosen at the class's spec level and may cost money to change.

Abilities (shared ability actions of NexusCore) go into three loadout slots. Cast with `/class cast`, sneak plus swap hands, or the focus item (right click casts, sneak and right click moves the slot). Cooldowns are stored in the database per class and ability, so switching class and back does not reset them.

## Balance
Attribute bonuses are base plus per level, applied as transient modifiers (never written to player data, removed on quit and on class change) and capped per attribute. Ability damage and healing are scaled by level and class multiplier and then capped. `/class simulate <class> <level>` and the admin balance menu show the numbers.

## Commands
`/class`, `list`, `choose`, `spec`, `abilities`, `loadout <slot> <ability>`, `cast [slot]`, `slot`, `wand`, `info`; admin: `simulate`, `stats`, `set <player> <class>`, `reset <player>`, `xp <player> <n>`, `reload`. Permissions `nexusclasses.use`, `.choose`, `.switch`, `.class.<id>`, `.bypass.cooldown`, `.admin`.

## Integration
Region flag `class-abilities`, events `ClassChangeEvent`, `ClassLevelUpEvent`, `ClassAbilityEvent`, placeholders `%nexus_classes_name|id|role|level|spec%`, Analytics counters when NexusAnalytics runs.

## Limits
XP is held in memory and saved on level-up, on quit and every 120 seconds, so a killed server loses the XP gained since the last save (the class choice itself is saved at once).

## Admin permissions

`nexusclasses.admin` includes these, which can also be given one by one (all op): `.players`, `.stats`, `.reload`. `plugin.yml` says what each allows.
