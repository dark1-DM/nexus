#!/usr/bin/env python3
"""Phase 6 test setup (run with the server stopped, after ./reset.sh): Skript script, DeluxeMenus menu, TAB header,
a MythicMobs test mob and quest, faster map refresh, and no Multiverse test world left from an earlier run."""
import os, re, shutil

S = '/home/user/testserver/plugins/'
ROOT = '/home/user/testserver/'


def edit(path, fn):
    with open(path) as f:
        s = f.read()
    n = fn(s)
    with open(path, 'w') as f:
        f.write(n)


# NexusCore: push map markers every 5 seconds for the test
edit(S + 'NexusCore/config.yml', lambda s: re.sub(r'refresh-seconds: \d+', 'refresh-seconds: 5', s))

# Skript: a command that runs a Nexus command for the player
os.makedirs(S + 'Skript/scripts', exist_ok=True)
with open(S + 'Skript/scripts/nexustest.sk', 'w') as f:
    f.write('command /sknexus:\n    trigger:\n        make player execute command "/balance"\n')

# DeluxeMenus: a menu whose button opens the Nexus warps menu
with open(S + 'DeluxeMenus/gui_menus/nexustest.yml', 'w') as f:
    f.write('''open_command: nexustest
size: 9
menu_title: 'DM Nexus test'
items:
  'warps':
    material: ENDER_PEARL
    slot: 0
    display_name: '&dOpen Nexus warps'
    left_click_commands:
      - '[player] warps'
    right_click_commands:
      - '[player] warps'
''')
def dm(s):
    if 'nexustest:' in s:
        return s
    return s.replace('gui_menus:\n', 'gui_menus:\n  nexustest:\n    file: nexustest.yml\n', 1)
edit(S + 'DeluxeMenus/config.yml', dm)

# TAB: a header line with a Nexus placeholder
def tab(s):
    if 'nexus_claims_chunks' in s:
        return s
    return s.replace('''      header:
        - "<#FFFFFF>&m''', '''      header:
        - "Nexus chunks: %nexus_claims_chunks%"
        - "<#FFFFFF>&m''', 1)
edit(S + 'TAB/config.yml', tab)

# MythicMobs: a harmless test mob; NexusQuests: a side quest to kill it
with open(S + 'MythicMobs/mobs/NexusTest.yml', 'w') as f:
    f.write("NexusTestPig:\n  Type: PIG\n  Display: 'Nexus Test Pig'\n  Health: 2\n")
QUEST = '''
  live-mythic:
    type: permanent
    name: "<#9D7BFF>Live mythic"
    icon: PORKCHOP
    objectives:
      - { type: KILL, targets: ["mythicmobs:NexusTestPig"], amount: 1 }
    rewards: { money: 10 }
'''
edit(S + 'NexusQuests/quests.yml', lambda s: s if 'live-mythic' in s else s.rstrip('\n') + '\n' + QUEST)

# Multiverse: forget the test world from an earlier run
shutil.rmtree(ROOT + 'mvtest', ignore_errors=True)
w = S + 'Multiverse-Core/worlds.yml'
if os.path.exists(w):
    def mv(s):
        return re.sub(r'\n(minecraft:)?mvtest:\n(  .*\n)*', '\n', s)
    edit(w, mv)
# a9 checks the AuraSkills hand-over (a7-setup turns it off) and doesn't want the origin chooser on join (a7-setup
# turns it on)
edit(S + 'NexusSkills/config.yml', lambda s: re.sub(r'(?m)^(auraskills:\n(?:  #.*\n)*  mode:) \w+', r'\1 auto', s))
edit(S + 'NexusOrigins/config.yml', lambda s: re.sub(r'(?m)^(  open-on-join:) \w+', r'\1 false', s))
print('a9 setup done')
