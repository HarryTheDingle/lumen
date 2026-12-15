// Lumen's voice service on the rooted LG (Node 8: no newer syntax). The Mi Box asks GET /listen; the LG listens through
// the Magic Remote (its own voice pop-up) and the words stream back, one JSON object a line:
//   {"event":"partial","text":"Harry Po"}  {"event":"result","text":"Harry Potter"}  {"event":"end"}
// Only the Mi Box (box-ip) and the TV itself may ask. Lumen finds this service through the box's Settings.Global
// "lumen_tv_voice", which 60-lumen-voice writes.
'use strict';
var http = require('http'), spawn = require('child_process').spawn, execFile = require('child_process').execFile, fs = require('fs');
var PORT = 7171, DIR = '/home/root/lumen-mibox';

function boxIp() { try { return fs.readFileSync(DIR + '/box-ip', 'utf8').trim(); } catch (e) { return ''; } }

var current = null;

http.createServer(function (req, res) {
  var ip = (req.socket.remoteAddress || '').replace(/^::ffff:/, '');
  if (ip !== boxIp() && ip !== '127.0.0.1') { res.statusCode = 403; return res.end(); }
  if (req.url === '/ping') return res.end('ok');
  if (req.url !== '/listen') { res.statusCode = 404; return res.end(); }

  if (current) { try { current.kill(); } catch (e) {} }
  res.writeHead(200, { 'Content-Type': 'application/x-ndjson', 'Cache-Control': 'no-store' });
  var p = spawn('luna-send', ['-i', '-w', '25000', 'luna://com.webos.service.voiceconductor/system/recognizeVoiceWithDetails',
    '{"subscribe":true,"runVoiceUi":true}']);
  current = p;
  var buf = '', done = false;

  function send(o) { if (!done) res.write(JSON.stringify(o) + '\n'); }
  function finish() {
    if (done) return;
    send({ event: 'end' });
    done = true;
    res.end();
    try { p.kill(); } catch (e) {}
    if (current === p) current = null;
  }

  p.stdout.on('data', function (d) {
    buf += d;
    var i;
    while ((i = buf.indexOf('\n')) >= 0) {
      var line = buf.slice(0, i); buf = buf.slice(i + 1);
      var o; try { o = JSON.parse(line); } catch (e) { continue; }
      var text = o.text && o.text[0];
      if (o.event === 'sttPartialResult' && text) send({ event: 'partial', text: text });
      else if (o.event === 'sttResult' && text) send({ event: 'result', text: text });
      else if (o.event === 'sessionEnd' || o.event === 'sttError' || o.returnValue === false) finish();
    }
  });
  p.on('exit', finish);
  // Lumen gave up (Back, or the mic pressed again): stop the TV listening too
  res.on('close', function () {
    if (done) return;
    done = true;
    try { p.kill(); } catch (e) {}
    execFile('luna-send', ['-n', '1', 'luna://com.webos.service.voiceconductor/cancelRecognition', '{}'], function () {});
  });
}).listen(PORT, '0.0.0.0');
