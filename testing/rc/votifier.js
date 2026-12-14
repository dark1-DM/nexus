// Minimal Votifier protocol 2 client for the live suite.
const net = require('net');
const crypto = require('crypto');
function sendVote({ token, service = 'TestList', user, address = '203.0.113.9', timestamp = Date.now(), port = 8192, badSignature = false, host = '127.0.0.1' }) {
  return new Promise((resolve) => {
    const s = net.connect(port, host);
    let buf = '', sent = false;
    s.on('data', d => {
      buf += d.toString();
      if (!sent && buf.includes('\n')) {
        sent = true;
        const challenge = buf.trim().split(' ')[2];
        const payload = JSON.stringify({ serviceName: service, username: user, address, timestamp, challenge });
        const sig = crypto.createHmac('sha256', badSignature ? 'wrong' : token).update(payload).digest('base64');
        const body = Buffer.from(JSON.stringify({ payload, signature: sig }));
        const head = Buffer.alloc(4); head.writeUInt16BE(0x733A, 0); head.writeUInt16BE(body.length, 2);
        s.write(Buffer.concat([head, body]));
      } else if (sent) { resolve(buf.slice(buf.indexOf('\n') + 1).trim()); s.end(); }
    });
    s.on('error', e => resolve('ERR ' + e.message));
    s.on('close', () => resolve(buf.slice(buf.indexOf('\n') + 1).trim() || 'closed'));
    setTimeout(() => { resolve('timeout'); s.destroy(); }, 5000);
  });
}
module.exports = { sendVote };
