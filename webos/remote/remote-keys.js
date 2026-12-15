// Tells the Mi Box when OK is really pressed and let go on the Magic Remote (Node 8: no newer syntax).
// Over HDMI-CEC the LG sends a held OK as a tap, a gap, then a burst of taps, so the box can't tell a hold from taps.
// lginputhook logs every button with its real state (1 down, 2 repeat, 0 up) to its log: this follows that log and
// streams OK's downs and ups, one per line ("down <n>" / "up <n>", n counting presses), to whoever asks on port 7172
// (only the box, from box-ip). Lumen and Lumen Launcher (CecHold) use it to act on release, or on a real hold.
'use strict';
var http = require('http'), fs = require('fs'), spawn = require('child_process').spawn;

var PORT = 7172, LOG = '/tmp/lginput-hook-lginput2.log', OK = 'keyid=163,';
var allowed = ['127.0.0.1'];
try { allowed.push(fs.readFileSync('/home/root/lumen-mibox/box-ip', 'utf8').trim()); } catch (e) {}

var clients = [], presses = 0, isDown = false;

function send(line) {
  clients.forEach(function (c) { try { c.write(line + '\n'); } catch (e) {} });
}

function follow() {
  var tail = spawn('tail', ['-F', '-n', '0', LOG]);
  var rest = '';
  tail.stdout.on('data', function (chunk) {
    var lines = (rest + chunk).split('\n');
    rest = lines.pop();
    lines.forEach(function (l) {
      if (l.indexOf(OK) < 0) return;
      if (l.indexOf('state=1') >= 0) { presses++; isDown = true; send('down ' + presses); }
      else if (l.indexOf('state=0') >= 0 && isDown) { isDown = false; send('up ' + presses); }
    });
  });
  tail.on('exit', function () { setTimeout(follow, 1000); });
}
follow();

http.createServer(function (req, res) {
  var from = (req.socket.remoteAddress || '').replace('::ffff:', '');
  if (allowed.indexOf(from) < 0 || req.url !== '/keys') { res.writeHead(403); res.end(); return; }
  res.writeHead(200, { 'Content-Type': 'text/plain' });
  req.socket.setNoDelay(true);
  res.write('hello ' + presses + (isDown ? ' down' : ' up') + '\n');
  clients.push(res);
  req.on('close', function () { clients = clients.filter(function (c) { return c !== res; }); });
}).listen(PORT);

// (a line now and then, so a connection that's gone is noticed at both ends)
setInterval(function () { send('ping'); }, 15000);
