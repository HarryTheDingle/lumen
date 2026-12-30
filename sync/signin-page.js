// Lumen's own pages for a phone, opened by the QR code on a TV: /signin?code= signs that TV in (or asks for an account),
// /torbox?code= takes a TorBox key for it. Nothing is kept in the browser.

const text = (v) => String(v || "").replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

export function tidyCode(raw) {
  const c = typeof raw === "string" ? raw.toUpperCase().replace(/[^0-9A-Z]/g, "") : "";
  return c.length === 8 ? `${c.slice(0, 4)}-${c.slice(4)}` : "";
}

const page = (title, body, script) => new Response(`<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="dark"><meta name="referrer" content="no-referrer"><title>${title} · Lumen</title>
<style>
*{box-sizing:border-box}[hidden]{display:none!important}
body{margin:0;min-height:100vh;background:#000;color:#f5f5f7;font:17px/1.45 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;display:flex;justify-content:center;padding:56px 24px 40px}
main{width:100%;max-width:400px}h1{font-size:30px;line-height:1.15;margin:0 0 10px;font-weight:700}p{color:#a1a1a6;margin:0 0 24px}
label{display:block;font-size:14px;color:#a1a1a6;margin:0 0 6px}
input{width:100%;font:inherit;color:#fff;background:#1c1c1e;border:2px solid transparent;border-radius:14px;padding:14px 16px;margin:0 0 16px;outline:0}
input:focus{border-color:#fff}#code{font:600 22px ui-monospace,Menlo,monospace;letter-spacing:.12em;text-transform:uppercase}
button{width:100%;font:inherit;font-weight:600;border:0;border-radius:99px;padding:15px;background:#fff;color:#000;margin-top:6px}
button:disabled{opacity:.45}button.plain{background:none;color:#fff;margin-top:10px}a{color:#fff}
#problem{color:#ff6961;margin:0 0 14px;min-height:0}:focus-visible{outline:3px solid #fff;outline-offset:3px}
</style></head><body><main>${body}</main><script>
const $=(i)=>document.getElementById(i);
async function send(path,body){const r=await fetch(path,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});const o=await r.json().catch(()=>({}));if(!r.ok)throw new Error(o.error||"That didn't work. Try again.");return o}
function done(t,w){$("form").hidden=true;$("title").textContent=t;$("words").textContent=w}
${script}
</script></body></html>`, {
  headers: {
    "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store", "X-Frame-Options": "DENY", "Referrer-Policy": "no-referrer",
    "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'",
  },
});

export const signInPage = (code) => page("Sign in", `
<h1 id="title">Sign in to Lumen</h1><p id="words">This signs in the TV showing this code. Only carry on if it's yours.</p>
<form id="form"><label for="code">Code on your TV</label><input id="code" value="${text(tidyCode(code))}" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="9" required>
<div id="nameRow" hidden><label for="name">Your name</label><input id="name" autocomplete="name" maxlength="40"></div>
<label for="email">Email</label><input id="email" type="email" autocomplete="username" required>
<label for="password">Password</label><input id="password" type="password" autocomplete="current-password" required>
<div id="problem" role="alert"></div><button id="go">Sign In</button><button id="swap" class="plain" type="button">Create an account</button></form>`, `
let making=false;
$("swap").onclick=()=>{making=!making;$("nameRow").hidden=!making;$("name").required=making;$("title").textContent=making?"Create your account":"Sign in to Lumen";$("go").textContent=making?"Create Account":"Sign In";$("swap").textContent=making?"I already have an account":"Create an account";$("password").autocomplete=making?"new-password":"current-password";$("problem").textContent=""};
$("form").onsubmit=async(e)=>{e.preventDefault();$("go").disabled=true;$("problem").textContent="";
try{const o=await send("/web/signin",{code:$("code").value,email:$("email").value,password:$("password").value,name:$("name").value,create:making});
$("password").value="";
if(o.status==="waiting")done("Request sent","Your account needs to be approved first. Your TV carries on by itself once it is.");else done("You're signed in","Your TV carries on by itself in a few seconds.")}
catch(x){$("problem").textContent=x.message}$("go").disabled=false};`);

export const torBoxPage = (code) => page("Add TorBox", `
<h1 id="title">Add your TorBox key</h1><p id="words">Copy your API key from <a href="https://torbox.app/settings" target="_blank" rel="noopener noreferrer">torbox.app/settings</a> and paste it here. Lumen sets up your streams with it.</p>
<form id="form"><label for="code">Code on your TV</label><input id="code" value="${text(tidyCode(code))}" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="9" required>
<label for="key">TorBox API key</label><input id="key" type="password" autocomplete="off" required>
<div id="problem" role="alert"></div><button id="go">Set Up Streams</button></form>`, `
$("form").onsubmit=async(e)=>{e.preventDefault();$("go").disabled=true;$("go").textContent="Setting up…";$("problem").textContent="";
try{await send("/web/torbox",{code:$("code").value,key:$("key").value});$("key").value="";done("Your streams are ready","Your TV carries on by itself in a few seconds.")}
catch(x){$("problem").textContent=x.message}$("go").disabled=false;$("go").textContent="Set Up Streams"};`);
