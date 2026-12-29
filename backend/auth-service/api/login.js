const crypto = require('node:crypto');

const FIREBASE_AUDIENCE =
  'https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit';
const USER_AGENT = 'Java/21.0.4';

module.exports = async function handler(req, res) {
  if (req.method !== 'POST') {
    return res.status(405).json({ error: 'Use POST.' });
  }
  if (!process.env.SERVICE_ACCOUNT_JSON) {
    return res.status(500).json({ error: 'This service has no SERVICE_ACCOUNT_JSON environment variable yet.' });
  }

  let body = req.body;
  if (typeof body === 'string') {
    try {
      body = JSON.parse(body);
    } catch {
      body = null;
    }
  }
  const { username, serverId } = body || {};
  if (typeof username !== 'string' || !/^\w{1,16}$/.test(username)
      || typeof serverId !== 'string' || !/^[0-9a-f]{16,64}$/i.test(serverId)) {
    return res.status(400).json({ error: 'Expected { username, serverId }.' });
  }

  const verifyUrl = 'https://sessionserver.mojang.com/session/minecraft/hasJoined'
    + '?username=' + encodeURIComponent(username)
    + '&serverId=' + encodeURIComponent(serverId);
  let mojang = null;
  let lastStatus = 0;
  let lastServer = '';
  for (let attempt = 0; attempt < 3; attempt++) {
    const response = await fetch(verifyUrl, { headers: { 'User-Agent': USER_AGENT } });
    lastStatus = response.status;
    lastServer = response.headers.get('server') || '';
    if (response.status === 200) {
      mojang = response;
      break;
    }
    if (response.status !== 204) {
      break;
    }
    await new Promise((resolve) => setTimeout(resolve, 400));
  }
  if (!mojang) {
    return res.status(401).json({
      error: 'Mojang did not confirm that login (its answer: ' + lastStatus
        + (lastServer ? ', server=' + lastServer : '') + ').',
      username,
    });
  }

  const profile = await mojang.json();
  if (!profile || typeof profile.id !== 'string' || profile.id.length !== 32) {
    return res.status(502).json({ error: 'Unexpected answer from Mojang.' });
  }

  const uuid = profile.id.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5').toLowerCase();
  try {
    const token = mintCustomToken(process.env.SERVICE_ACCOUNT_JSON, uuid);
    return res.status(200).json({ token, uuid, username: profile.name });
  } catch (e) {
    return res.status(500).json({ error: 'Could not sign the Firebase token: ' + e.message });
  }
};

function mintCustomToken(serviceAccountJson, uid) {
  const account = JSON.parse(serviceAccountJson);
  const now = Math.floor(Date.now() / 1000);
  const header = { alg: 'RS256', typ: 'JWT' };
  const claims = {
    iss: account.client_email,
    sub: account.client_email,
    aud: FIREBASE_AUDIENCE,
    iat: now,
    exp: now + 3600,
    uid,
  };
  const signingInput = base64url(JSON.stringify(header)) + '.' + base64url(JSON.stringify(claims));
  const signer = crypto.createSign('RSA-SHA256');
  signer.update(signingInput);
  const signature = signer.sign(account.private_key);
  return signingInput + '.' + base64url(signature);
}

function base64url(input) {
  return Buffer.from(input).toString('base64url');
}
