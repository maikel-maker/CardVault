// Scripts de lecture exécutés DANS les pages des sites (navigateur caché).
// Chacun renvoie null tant que la page n'est pas prête, {go:url} pour changer de page, ou le résultat.
var SCRAPERS = {};

// ---------- PriceCharting : recherche (liste de cartes) ou fiche d'une carte ----------
SCRAPERS.pc = function () {
  var d = document; if (!d.body) return null;
  window.__cvT = window.__cvT || Date.now(); var waited = Date.now() - window.__cvT;
  var head = (d.title || '') + ' ' + d.body.innerText.slice(0, 300);
  if (/just a moment|attention required|access denied|verify you are human/i.test(head)) return waited > 20000 ? { err: 'blocked', title: d.title } : null;
  function usd(s) { if (!s) return null; var m = String(s).replace(/,/g, '').match(/\$\s*([\d.]+)/); return m ? parseFloat(m[1]) : null; }
  function txt(el) { return el ? (el.innerText || el.textContent || '').trim() : ''; }
  function abs(u) { try { return new URL(u, location.href).href.split('?')[0]; } catch (e) { return u; } }

  if (/\/game\//.test(location.pathname)) {
    if (d.readyState !== 'complete' && waited < 8000) return null;
    var h1 = d.querySelector('#product_name') || d.querySelector('h1');
    var setA = h1 && h1.querySelector('a');
    var name = txt(h1); if (setA) name = name.replace(txt(setA), '').trim();
    var cell = d.querySelector('#used_price .js-price') || d.querySelector('#used_price .price') || d.querySelector('#used_price');
    var price = usd(txt(cell));
    if (price == null) { var any = d.querySelector('.js-price'); price = usd(txt(any)); }
    var img = d.querySelector('#product_details img') || d.querySelector('.cover img') || d.querySelector('img[src*="googleapis"]');
    return { items: [{ name: name || d.title, set: txt(setA), url: abs(location.href), usd: price, img: img ? img.src : '' }] };
  }

  var rows = d.querySelectorAll('#games_table tbody tr');
  if (!rows.length) rows = d.querySelectorAll('tr[id^="product-"]');
  if (!rows.length) {
    if (/no results|did not find|didn.t find|0 results/i.test(d.body.innerText)) return { items: [] };
    return waited > 8000 ? { items: [], note: 'structure inconnue', text: d.body.innerText.slice(0, 300) } : null;
  }
  var items = [];
  for (var i = 0; i < rows.length && items.length < 40; i++) {
    var r = rows[i];
    var a = r.querySelector('td.title a') || r.querySelector('a[href*="/game/"]');
    if (!a) continue;
    var pc = r.querySelector('td.used_price .js-price') || r.querySelector('td.used_price') || r.querySelector('.js-price');
    var im = r.querySelector('img');
    items.push({
      name: txt(a), set: txt(r.querySelector('td.console')) || '',
      url: abs(a.getAttribute('href')), usd: usd(txt(pc)),
      img: im ? (im.getAttribute('data-src') || im.src || '') : ''
    });
  }
  return { items: items };
};

// ---------- eBay : annonces VENDUES ----------
SCRAPERS.ebay = function () {
  var d = document; if (!d.body) return null;
  window.__cvT = window.__cvT || Date.now(); var waited = Date.now() - window.__cvT;
  var head = (d.title || '') + ' ' + d.body.innerText.slice(0, 600);
  if (/pardon our interruption|security measure|captcha|are you a human|robot/i.test(head)) return waited > 20000 ? { err: 'blocked', title: d.title } : null;
  if (/error page/i.test(d.title) || /something went wrong on our end/i.test(head)) return waited > 3000 ? { err: 'blocked', title: d.title } : null;
  var lis = d.querySelectorAll('ul.srp-results > li');
  if (!lis.length) lis = d.querySelectorAll('li.s-item, li.s-card');
  if (!lis.length) {
    if (/no exact matches|0 results|aucun résultat/i.test(d.body.innerText)) return { items: [] };
    return waited > 9000 ? { items: [], note: 'structure inconnue', text: d.body.innerText.slice(0, 300) } : null;
  }
  var out = [];
  for (var i = 0; i < lis.length; i++) {
    var c = lis[i];
    var all = (c.innerText || '');
    // Après ce séparateur, eBay montre des résultats « approchants » : on s'arrête.
    if (/fewer words|moins de mots|results matching fewer/i.test(all) && !c.querySelector('.s-item__price, .s-card__price')) break;
    var tEl = c.querySelector('.s-item__title, .s-card__title, [role="heading"]');
    var pEl = c.querySelector('.s-item__price, .s-card__price');
    if (!tEl || !pEl) continue;
    var title = (tEl.innerText || '').replace(/^new listing/i, '').trim();
    if (/shop on ebay/i.test(title)) continue;
    var sEl = c.querySelector('.s-item__caption, .s-card__caption, .s-item__caption--signal');
    out.push({ t: title, p: (pEl.innerText || '').trim(), s: sEl ? sEl.innerText.trim() : '' });
    if (out.length >= 60) break;
  }
  return { items: out, url: location.href };
};

// ---------- Cardmarket : recherche → fiche → « Price Trend » ----------
// Le numéro voulu est passé via le hash de l'URL (#num=OP01-120).
SCRAPERS.cm = function () {
  var d = document; if (!d.body) return null;
  window.__cvT = window.__cvT || Date.now(); var waited = Date.now() - window.__cvT;
  var head = (d.title || '') + ' ' + d.body.innerText.slice(0, 300);
  if (/just a moment|attention required|verify you are human|checking your browser/i.test(head)) return waited > 25000 ? { err: 'blocked', title: d.title } : null;
  if (/please log ?in to continue/i.test(head)) return { err: 'login', title: d.title };
  function num(s) { if (!s) return null; var m = String(s).match(/([\d.,]+)\s*€/); if (!m) return null; var v = m[1]; if (/,\d{2}$/.test(v)) v = v.replace(/\./g, '').replace(',', '.'); else v = v.replace(/,/g, ''); return parseFloat(v); }
  if (/\/Products\/Singles\//.test(location.pathname)) {
    if (d.readyState !== 'complete' && waited < 8000) return null;
    var res = { url: location.href.split('?')[0].split('#')[0], name: (d.querySelector('h1') || {}).innerText || d.title };
    var dts = d.querySelectorAll('dt');
    for (var i = 0; i < dts.length; i++) {
      var k = (dts[i].innerText || '').trim().toLowerCase(), dd = dts[i].nextElementSibling, v = dd ? num(dd.innerText) : null;
      if (v == null) continue;
      if (k.indexOf('trend') >= 0 || k.indexOf('tendance') >= 0) res.trend = v;
      else if (k.indexOf('30') >= 0) res.avg30 = v;
      else if (k.indexOf('from') >= 0 || k.indexOf('partir') >= 0) res.from = v;
    }
    if (res.trend == null && res.avg30 == null) return waited > 9000 ? { err: 'pas de prix sur la fiche', url: res.url, text: d.body.innerText.slice(0, 300) } : null;
    return res;
  }
  var want = decodeURIComponent((location.hash.match(/num=([^&]+)/) || [])[1] || '').toLowerCase();
  var links = d.querySelectorAll('a[href*="/Products/Singles/"]');
  if (!links.length) {
    if (/no results|keine|aucun/i.test(d.body.innerText) && waited > 3000) return { items: [], err: 'aucun résultat' };
    return waited > 9000 ? { err: 'structure inconnue', text: d.body.innerText.slice(0, 300) } : null;
  }
  var pick = null;
  if (want) for (var j = 0; j < links.length && !pick; j++) {
    var row = links[j].closest('[id^="productRow"]') || links[j].parentElement;
    if (row && (row.innerText || '').toLowerCase().replace(/\s/g, '').indexOf(want.replace(/\s/g, '')) >= 0) pick = links[j];
  }
  if (!pick) pick = links[0];
  return { go: new URL(pick.getAttribute('href'), location.href).href };
};

// ---------- Sonde de diagnostic : décrit la structure d'une page ----------
SCRAPERS.probe = function () {
  var d = document; if (!d.body) return null;
  window.__cvT = window.__cvT || Date.now(); if (Date.now() - window.__cvT < 7000) return null;
  var sel = ['ul.srp-results > li', 'li.s-item', 'li.s-card', '.s-card__price', '.s-item__price', '[id^="productRow"]', 'a[href*="/Products/Singles/"]', 'dt', '.table-body'];
  var counts = sel.map(function (s) { return s + '=' + d.querySelectorAll(s).length; }).join(' ');
  var lis = d.querySelectorAll('ul.srp-results > li, li.s-card, li.s-item, [id^="productRow"]');
  var ex = lis.length ? lis[Math.min(2, lis.length - 1)].outerHTML.replace(/\s+/g, ' ').slice(0, 1800) : d.body.outerHTML.replace(/\s+/g, ' ').slice(0, 1800);
  return { title: d.title, url: location.href, counts: counts, text: d.body.innerText.replace(/\s+/g, ' ').slice(0, 700), ex: ex };
};
