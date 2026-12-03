# Load test settings for p1.js: room for the bots and no login throttle.
import re
S = '/home/user/testserver'
p = S + '/server.properties'; t = open(p).read(); t = re.sub(r'(?m)^max-players=.*$', 'max-players=100', t); open(p, 'w').write(t)
p = S + '/bukkit.yml'; t = open(p).read(); t = re.sub(r'(?m)^(\s*connection-throttle:).*$', r'\1 -1', t); open(p, 'w').write(t)
print('p1 setup done')
# GriefPrevention allows 3 players per IP address; every bot comes from 127.0.0.1.
p = S + '/plugins/GriefPreventionData/config.yml'; t = open(p).read(); t = re.sub(r'(?m)^(\s*MaxPlayersPerIpAddress:).*$', r'\1 1000', t); open(p, 'w').write(t)
# The bots chat on a timer, which GriefPrevention's spam guard would (rightly) ban.
p = S + '/plugins/GriefPreventionData/config.yml'; t = open(p).read(); t = re.sub(r'(?m)^(\s{2}Spam:\s*\n\s{4}Enabled:).*$', r'\1 false', t); open(p, 'w').write(t)
