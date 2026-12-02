/* Stellt window.claude.use('db' | 'user' | 'assets' | 'mcp') für die App nach (docs/SPEC.md 3.2).
   Läuft vor der Seite (addDocumentStartJavaScript). Nur die Teilmenge, die ringbuch.html nutzt. */
(function () {
  if (!window.RingbuchNative || (window.claude && window.claude.use)) return;

  const pending = {};
  let seq = 0;
  window.__nativeResolve = function (id, ok, text) {
    const p = pending[id]; if (!p) return;
    delete pending[id];
    if (ok) { try { p.resolve(JSON.parse(text)); } catch (e) { p.reject(e); } }
    else p.reject(Object.assign(new Error(String(text)), { code: 'native_error' }));
  };
  function call(method, args) {
    return new Promise((resolve, reject) => {
      const id = 'c' + (++seq);
      pending[id] = { resolve, reject };
      try { window.RingbuchNative.call(id, method, JSON.stringify(args || {})); }
      catch (e) { delete pending[id]; reject(e); }
    });
  }

  window.__ringbuchCall = call; // generischer nativer Aufruf für die Seite (z. B. Update-Knopf)

  const clean = p => String(p).split('/').filter(Boolean).join('/');

  function docRef(path) {
    path = clean(path);
    return {
      path,
      async get() {
        const v = await call('db.get', { path });
        return { exists: v !== null, id: path.split('/').pop(), data: () => (v === null ? undefined : v) };
      },
      async set(obj) { await call('db.set', { path, json: JSON.stringify(obj) }); },
      async delete() { await call('db.delete', { path }); },
      collection: name => collectionRef(path + '/' + name),
    };
  }
  function collectionRef(path) {
    path = clean(path);
    return {
      path,
      doc: id => docRef(path + '/' + id),
      async get() {
        const list = await call('db.list', { path });
        return { docs: list.map(d => { const v = JSON.parse(d.json); return { id: d.id, exists: true, data: () => v }; }) };
      },
    };
  }
  const db = { doc: docRef, collection: collectionRef };

  const user = { id: async () => 'local' };

  const toBase64 = blob => new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).split(',')[1] || '');
    r.onerror = () => reject(r.error);
    r.readAsDataURL(blob);
  });
  const EXT = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp', 'image/gif': 'gif' };
  const assets = {
    async upload(blob) {
      return call('assets.put', { base64: await toBase64(blob), ext: EXT[blob.type] || 'png' });
    },
    async delete(id) { await call('assets.delete', { id: String(id) }); },
  };

  window.claude = Object.assign(window.claude || {}, {
    use: async function (name) {
      switch (name) {
        case 'db': return db;
        case 'user': return user;
        case 'assets': return assets;
        case 'mcp': return null; // Drive-Sicherung läuft in der App nativ (M6)
        default: return null;
      }
    },
  });
})();
