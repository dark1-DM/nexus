import re,sys
sid,root=sys.argv[1],sys.argv[2]
secret=open('/root/testing/net.secret').read().strip()
p=root+'/plugins/NexusNetwork/config.yml'
s=open(p).read()
s=re.sub(r'(server:\n  # [^\n]*\n  id: )"[^"]*"',r'\1"%s"'%sid,s,count=1)
s=re.sub(r'(  secret: )""',r'\1"%s"'%secret,s,count=1)
open(p,'w').write(s)
