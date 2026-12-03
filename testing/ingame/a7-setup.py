# Server-side setup for a7.js (Phase 4). Run with the server up; a7.js reloads the modules itself.
# - NexusCombat: config safe zone "arena-spawn" (box x/z 700..720), logout bodies on
# - WorldGuard: region "pvpfree" (x/z 800..815) with pvp deny
# - NexusQuests: a story chain (with quest XP), a VISIT side quest and a level-locked quest, in the new format
# - NexusOrigins: selection opens on join again
import re, sys
S = '/home/user/testserver/plugins/'

def edit(path, fn):
    s = open(path).read(); n = fn(s); open(path, 'w').write(n)

def combat(s):
    s = s.replace('  zones: {}', '  zones:\n    arena-spawn:\n      world: world\n      from: [700, -64, 700]\n      to: [720, 320, 720]', 1)
    s = re.sub(r'(  npc:\n    enabled: )false', r'\1true', s, count=1)
    return s
edit(S + 'NexusCombat/config.yml', combat)

def wg(s):
    if 'pvpfree' in s:
        return s
    return s + '''    pvpfree:
        min: {x: 800, y: -64, z: 800}
        max: {x: 815, y: 319, z: 815}
        members: {}
        flags: {pvp: deny}
        owners: {}
        type: cuboid
        priority: 0
'''
edit(S + 'WorldGuard/worlds/world/regions.yml', wg)

QUESTS = '''
  live-arrival:
    type: story
    category: mining
    name: "<#FFB86B>Live arrival"
    icon: FILLED_MAP
    accept: true
    quest-xp: 100
    objectives:
      - { type: MINE, target: STONE, amount: 2 }
    rewards: { money: 300 }
    next: live-second
  live-second:
    type: story
    name: "<#FFB86B>Live second"
    icon: LANTERN
    objectives:
      - { type: MINE, target: STONE, amount: 1 }
    rewards: { money: 50 }
  live-visit:
    type: permanent
    name: "<#9D7BFF>Live visit"
    icon: COMPASS
    objectives:
      - { type: VISIT, location: { world: world, x: 900, y: -60, z: 900, radius: 4 } }
    rewards: { money: 25 }
  live-veteran:
    type: permanent
    name: "<#9D7BFF>Live veteran"
    icon: NETHER_STAR
    min-level: 2
    objectives:
      - { type: KILL, target: ZOMBIE, amount: 1 }
'''
edit(S + 'NexusQuests/quests.yml', lambda s: s if 'live-arrival' in s else s.rstrip('\n') + '\n' + QUESTS)
edit(S + 'NexusOrigins/config.yml', lambda s: s.replace('  open-on-join: false', '  open-on-join: true', 1))
print('a7 setup done')

# GriefPrevention: the settings NexusCombat docs recommend next to it (Nexus new-player protection and logout
# bodies replace GriefPrevention's fresh-spawn protection and logout punishment).
def gp(s):
    s = s.replace('ProtectFreshSpawns: true', 'ProtectFreshSpawns: false')
    return s.replace('PunishLogout: true', 'PunishLogout: false')
edit(S + 'GriefPreventionData/config.yml', gp)
print('a7 GriefPrevention settings done')

# NexusSkills: a7 checks NexusSkills' own XP, so it must not hand over to AuraSkills (a9 checks the hand-over).
edit(S + 'NexusSkills/config.yml', lambda s: re.sub(r'(?m)^(auraskills:\n(?:  #.*\n)*  mode:) \w+', r'\1 off', s))
