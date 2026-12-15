// Sends one shell command to an Android box over network ADB (port 5555). Written for the LG TV's Node 8: no BigInt,
// no newer syntax. Usage: node adbsend.js <host> <keyfile> <command...>
// keyfile is an `adb keygen` private key; keyfile.pub is sent the first time, when the box asks "Allow debugging?".
'use strict';
var net = require('net'), fs = require('fs'), crypto = require('crypto');

var host = process.argv[2], keyFile = process.argv[3], command = process.argv.slice(4).join(' ');
var key = fs.readFileSync(keyFile, 'utf8'), pub = fs.readFileSync(keyFile + '.pub', 'utf8').trim();

var A = { CNXN: 0x4e584e43, AUTH: 0x48545541, OPEN: 0x4e45504f, OKAY: 0x59414b4f, WRTE: 0x45545257, CLSE: 0x45534c43 };
var SHA1_PREFIX = Buffer.from('3021300906052b0e03021a05000414', 'hex');

function packet(cmd, arg0, arg1, data) {
  data = data || Buffer.alloc(0);
  var h = Buffer.alloc(24), sum = 0;
  for (var i = 0; i < data.length; i++) sum = (sum + data[i]) >>> 0;
  h.writeUInt32LE(cmd, 0); h.writeUInt32LE(arg0 >>> 0, 4); h.writeUInt32LE(arg1 >>> 0, 8);
  h.writeUInt32LE(data.length, 12); h.writeUInt32LE(sum, 16); h.writeUInt32LE((cmd ^ 0xffffffff) >>> 0, 20);
  return Buffer.concat([h, data]);
}

var sock = net.connect(5555, host), buf = Buffer.alloc(0), signed = false, output = '';
var timer = setTimeout(function () { console.error('timed out (is "Allow debugging" waiting on the box?)'); process.exit(2); }, 8000);
sock.on('error', function (e) { console.error(e.message); process.exit(1); });
sock.on('connect', function () { sock.write(packet(A.CNXN, 0x01000000, 4096, Buffer.from('host::lumen-lg\0'))); });
sock.on('data', function (chunk) {
  buf = Buffer.concat([buf, chunk]);
  while (buf.length >= 24) {
    var len = buf.readUInt32LE(12);
    if (buf.length < 24 + len) return;
    var cmd = buf.readUInt32LE(0), arg0 = buf.readUInt32LE(4), arg1 = buf.readUInt32LE(8), data = buf.slice(24, 24 + len);
    buf = buf.slice(24 + len);
    handle(cmd, arg0, arg1, data);
  }
});

function handle(cmd, arg0, arg1, data) {
  if (cmd === A.AUTH && arg0 === 1) {
    if (!signed) {
      signed = true;
      var sig = crypto.privateEncrypt({ key: key, padding: crypto.constants.RSA_PKCS1_PADDING }, Buffer.concat([SHA1_PREFIX, data]));
      sock.write(packet(A.AUTH, 2, 0, sig));
    } else {
      sock.write(packet(A.AUTH, 3, 0, Buffer.from(pub + '\0')));
    }
  } else if (cmd === A.CNXN) {
    sock.write(packet(A.OPEN, 1, 0, Buffer.from('shell:' + command + '\0')));
  } else if (cmd === A.WRTE) {
    output += data.toString();
    sock.write(packet(A.OKAY, 1, arg0));
  } else if (cmd === A.CLSE) {
    sock.write(packet(A.CLSE, 1, arg0));
    clearTimeout(timer);
    if (output) process.stdout.write(output);
    sock.end(); process.exit(0);
  }
}
