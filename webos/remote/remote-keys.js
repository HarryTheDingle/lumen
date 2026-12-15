// Times the Magic Remote's buttons on the rooted LG (Node 8: no newer syntax), so holding a button can do something a tap
// doesn't. It only reads the remote's input devices, never takes them: LG still gets every press as before.
//   Settings held → LG's full settings (a tap still opens LG's quick settings).
// Every press goes to /tmp/remote-keys.log (code, how long it was held), for working out what a button sends.
'use strict';
var fs = require('fs'), execFile = require('child_process').execFile;

var HOLD_MS = 700, LOG = '/tmp/remote-keys.log';
// struct input_event: 16 bytes for a 32-bit process, 24 for a 64-bit one
var SIZE = process.arch === 'arm64' || process.arch === 'x64' ? 24 : 16, TIME = SIZE - 8;

function launch(id) { execFile('luna-send', ['-n', '1', 'luna://com.webos.applicationManager/launch', JSON.stringify({ id: id })], function () {}); }

var HOLDS = {
  139: function () { launch('com.palm.app.settings'); }  // Settings
};

function log(line) {
  try {
    if (fs.existsSync(LOG) && fs.statSync(LOG).size > 200000) fs.renameSync(LOG, LOG + '.old');
    fs.appendFileSync(LOG, new Date().toISOString() + ' ' + line + '\n');
  } catch (e) {}
}

// The remote's devices, from the kernel's list: "LGE M-RCU …" (the Magic Remote), "LGE RCU" (infrared) and the like
function remotes() {
  var out = [];
  fs.readFileSync('/proc/bus/input/devices', 'utf8').split('\n\n').forEach(function (block) {
    var name = (/N: Name="([^"]*)"/.exec(block) || [])[1] || '';
    var ev = (/H: Handlers=.*\b(event\d+)/.exec(block) || [])[1];
    if (ev && /^LGE /.test(name)) out.push({ name: name, path: '/dev/input/' + ev });
  });
  return out;
}

var down = {};  // code → { at, timer, held }

function key(dev, code, value) {
  if (value === 1) {
    var d = { at: Date.now(), held: false, timer: null };
    if (HOLDS[code]) d.timer = setTimeout(function () { d.held = true; log('hold ' + code + ' → action'); HOLDS[code](); }, HOLD_MS);
    down[code] = d;
  } else if (value === 0 && down[code]) {
    var p = down[code];
    clearTimeout(p.timer);
    delete down[code];
    log(dev + ' key ' + code + ' ' + (Date.now() - p.at) + ' ms' + (p.held ? ' (held)' : ''));
  }
}

remotes().forEach(function (r) {
  var buf = Buffer.alloc(0);
  var s = fs.createReadStream(r.path);
  s.on('data', function (chunk) {
    buf = Buffer.concat([buf, chunk]);
    while (buf.length >= SIZE) {
      var type = buf.readUInt16LE(TIME), code = buf.readUInt16LE(TIME + 2), value = buf.readInt32LE(TIME + 4);
      buf = buf.slice(SIZE);
      if (type === 1) key(r.name, code, value);
    }
  });
  s.on('error', function (e) { log('can\'t read ' + r.path + ': ' + e.message); });
  log('reading ' + r.name + ' (' + r.path + ')');
});
