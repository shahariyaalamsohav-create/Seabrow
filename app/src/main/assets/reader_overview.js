(function() {
  try {
    if (document.documentElement.hasAttribute('data-foss-reader')) return 'ALREADY_READER';

    var S = window.__fossShared;
    function upgradeThumbUrl(u) {
      if (!u) return '';
      return u
        .replace(/\/s(?:72|160|200|320|400)(?:-[a-z0-9-]+)?\//i, '/s800/')
        .replace(/\/w\d+-h\d+(?:-[a-z0-9-]+)?\//i, '/s800/')
        .replace(/=(?:s|w)(?:72|160|200|320|400)(?:-[a-z0-9-]+)?$/i, '=w800')
        .replace(/([?&](?:w|width|resize)=)(?:72|150|160|200|300|320|400)\b/i, '$1800')
        .replace(/\/16x9-small\//i, '/16x9-big/')
        .replace(/\/1x1-small\//i, '/16x9-big/');
    }
    function extractImgFromEl(root) {
      if (!root || !S) return '';
      var u = S.findImg(root, false);

      // 1. Lazy-Load-Attribute (data-src, data-original, etc.) direkt auf <img> prüfen
      if (!u && root.querySelectorAll) {
        var imgs = root.querySelectorAll('img');
        for (var j = 0; j < imgs.length; j++) {
          var lazy = imgs[j].getAttribute('data-src') ||
                     imgs[j].getAttribute('data-lazy-src') ||
                     imgs[j].getAttribute('data-original') ||
                     imgs[j].getAttribute('data-url') ||
                     imgs[j].getAttribute('data-hi-res-src');
          if (lazy) {
            var candLazy = S.abs(lazy);
            if (candLazy && !S.isBadImg(candLazy, false)) { u = candLazy; break; }
          }
        }
      }

      // 2. <noscript>-Blöcke auslesen (typisch für Blogger / Der Postillon)
      if (!u && root.querySelectorAll) {
        var noscripts = root.querySelectorAll('noscript');
        for (var n = 0; n < noscripts.length; n++) {
          var nsHtml = (noscripts[n].textContent || noscripts[n].innerHTML || '').replace(/&quot;/g, '"');
          var mNs = nsHtml.match(/src=["'](https?:\/\/[^"']+)["']/i);
          if (mNs) {
            var candNs = S.abs(mNs[1]);
            if (candNs && !S.isBadImg(candNs, false)) { u = candNs; break; }
          }
        }
      }

      // 3. Inline-Scripts (z. B. Blogger bp_thumbnail_resize) nach Bild-URLs durchsuchen
      if (!u && root.querySelectorAll) {
        var scripts = root.querySelectorAll('script');
        for (var i = 0; i < scripts.length; i++) {
          var st = (scripts[i].textContent || '').replace(/\\\//g, '/').replace(/\\u002F/gi, '/');
          var m = st.match(/https?:\/\/[^"'\s\\]+\.(?:jpe?g|png|webp|avif)(?:\?[^"'\s\\]*)?|https?:\/\/(?:blogger\.googleusercontent\.com|lh[3-6]\.googleusercontent\.com|[1-4]\.bp\.blogspot\.com|bp\.blogspot\.com)\/[^"'\s\\]+/i);
          if (m) {
            var cand = S.abs(m[0]);
            if (cand && !S.isBadImg(cand, false)) { u = cand; break; }
          }
        }
      }

      // 4. Inline background-image (z. B. .snippet-thumbnail) prüfen
      if (!u && root.querySelectorAll) {
        var bgEls = root.querySelectorAll('[style*="background-image"]');
        for (var b = 0; b < bgEls.length; b++) {
          var mBg = (bgEls[b].style.backgroundImage || '').match(/url\(["']?(https?:\/\/[^"')]+)["']?\)/i);
          if (mBg) {
            var candBg = S.abs(mBg[1]);
            if (candBg && !S.isBadImg(candBg, false)) { u = candBg; break; }
          }
        }
      }

      return upgradeThumbUrl(u);
    }

    function cleanSnippetText(raw, titleStr) {
      if (!raw) return '';
      var t = raw.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
      if (titleStr && t.toLowerCase().indexOf(titleStr.toLowerCase()) === 0) {
        t = t.slice(titleStr.length).replace(/^[\s:–—-]+/, '').trim();
      }
      t = t.replace(/\s*(?:weiterlesen|mehr\s*lesen|read\s*more|continue\s*reading|lire\s*la\s*suite|leer\s*m[áa]s|leggi\s*tutto|mehr)\s*[»›→.]*$/i, '').trim();
      t = t.replace(/\s*Von\s+[^.]{2,50}\.?\s*$/i, '').trim();
      if (!t || t === titleStr || t.length < 25) return '';
      if (/^(?:weiterlesen|read more|mehr|weitere\s+\S+|more\s+\S+|kommentare|comments|\d+\s*(?:kommentare|comments))\b/i.test(t) && t.length < 45) return '';
      return t;
    }

    function extractDescFromScope(scope, titleStr) {
      if (!scope) return '';
      var descSelectors = 'p, .post-body, .entry-content, .post-snippet, [class*="snippet"], [class*="summary"], [class*="excerpt"], [class*="lead"], [class*="intro"], [class*="teaser-text"], [class*="description"], [class*="shorttext"]';
      var pEls = scope.querySelectorAll(descSelectors);
      for (var pi = 0; pi < pEls.length; pi++) {
        if (pEls[pi].closest('nav, header, footer, aside, [class*="meta"], [class*="date"], [class*="author"], [class*="share"], [class*="comment"], [class*="label"], [class*="tag"]')) continue;
        var c = cleanSnippetText(pEls[pi].textContent, titleStr);
        if (c) return c;
      }
      var tas = scope.querySelectorAll('textarea');
      for (var ti = 0; ti < tas.length; ti++) {
        var taTxt = cleanSnippetText(tas[ti].value || tas[ti].textContent, titleStr);
        if (taTxt) return taTxt;
      }
      if (scope.querySelectorAll('h1, h2, h3').length <= 1) {
        var clone = scope.cloneNode(true);
        clone.querySelectorAll('h1, h2, h3, h4, script, style, nav, header, footer, aside, button, time, [class*="meta"], [class*="date"], [class*="author"], [class*="share"], [class*="comment"], [class*="label"], [class*="tag"], [class*="kicker"], [class*="topline"]').forEach(function(n) { n.remove(); });
        var directTxt = cleanSnippetText(clone.textContent, titleStr);
        if (directTxt) return directTxt;
      }
      return '';
    }

    var linksByHref = {};
    document.querySelectorAll('a[href]').forEach(function(link) {
      if (!link.href || !link.href.startsWith('http')) return;
      var clean = link.href.split('#')[0];
      if (!linksByHref[clean]) linksByHref[clean] = [];
      linksByHref[clean].push(link);
    });

    var byHref = {};
    var order = [];

    document.querySelectorAll('article a, .post a, [class*="teaser"] a, h1 a, h2 a, h3 a, a h2, a h3').forEach(function(el) {
      if (el.closest('nav, footer, [role="navigation"], [class*="menu"], [class*="nav"], [aria-hidden="true"]')) return;
      if (el.closest('header') && !el.closest('article, main, .post, [class*="teaser"]')) return;
      var a = el.tagName === 'A' ? el : el.closest('a');
      if (!a || !a.href || !a.href.startsWith('http')) return;
      var href = a.href.split('#')[0];
      if (href === window.location.href.split('#')[0]) return;

      var title = (el.textContent || a.textContent || '').replace(/\s*(?:pfeil\s+(?:rechts|links)|arrow\s+(?:right|left))\s*$/i, '').replace(/\s+/g, ' ').trim();
      if (title.length < 18 || title.length > 180) return;
      var lower = title.toLowerCase();
      if (/\b(abo|newsletter|spenden|login|anmelden|registrieren|subscribe|sign in|donate|register)\b/.test(lower)) return;
      if (/\b(google|apple\s*news|whatsapp|telegram|flipboard|msn)\b/.test(lower) && /\b(bevorzugen|folgen|abonnieren|follow|prefer|subscribe|suivez|seguir)\b/.test(lower)) return;
      if (/^(?:neueste\s+nachrichten|alle\s+meldungen|weitere\s+meldungen|mehr\s+nachrichten|latest\s+news|all\s+news|more\s+news)$/i.test(lower)) return;

      var box = a.closest('article, .post, .post-outer, .mobile-post-outer, .hentry, [class*="post-outer"], [class*="blog-post"], [class*="entry"], [class*="teaser"], [class*="card"], [class*="story"], [class*="article-item"], li, section');
      var imgUrl = extractImgFromEl(box);
      if (!imgUrl && linksByHref[href]) {
        for (var li = 0; li < linksByHref[href].length && !imgUrl; li++) {
          var siblingLink = linksByHref[href][li];
          imgUrl = extractImgFromEl(siblingLink) || extractImgFromEl(siblingLink.parentElement);
        }
      }

      if (!imgUrl) {
        var headingEl = a.closest('h1, h2, h3, h4') || a;
        var sib = headingEl.nextElementSibling || (headingEl.parentElement && headingEl.parentElement.nextElementSibling);
        if (sib && sib.querySelectorAll('h1, h2, h3').length === 0) {
          imgUrl = extractImgFromEl(sib);
        }
        if (!imgUrl) {
          var prevSib = headingEl.previousElementSibling || (headingEl.parentElement && headingEl.parentElement.previousElementSibling);
          if (prevSib && prevSib.querySelectorAll('h1, h2, h3').length === 0) {
            imgUrl = extractImgFromEl(prevSib);
          }
        }
      }

      if (!imgUrl) {
        var p = a.parentElement;
        for (var depth = 0; depth < 5 && p && p.tagName !== 'BODY' && p.tagName !== 'MAIN'; depth++) {
          if (p.querySelectorAll('h1, h2, h3').length <= 1) {
            imgUrl = extractImgFromEl(p);
            if (imgUrl) break;
          }
          p = p.parentElement;
        }
      }

      var kicker = '';
      if (box) {
        var k = box.querySelector('[class*="kicker"], [class*="dachzeile"], [class*="topline"], [class*="category"], [class*="ressort"], h4');
        if (k) {
          kicker = (k.textContent || '').replace(/\s+/g, ' ').trim();
          if (kicker === title || kicker.length < 3 || kicker.length > 55) kicker = '';
        }
      }
      if (kicker && title.toLowerCase().indexOf(kicker.toLowerCase()) === 0) {
        var trimmedTitle = title.substring(kicker.length).replace(/^[\s:–—-]+/, '').trim();
        if (trimmedTitle.length >= 10) title = trimmedTitle;
      }

      var desc = extractDescFromScope(box, title);
      if (!desc) {
        var up = a.parentElement;
        for (var d = 0; d < 5 && up && up.tagName !== 'BODY' && up.tagName !== 'MAIN'; d++) {
          if (up.querySelectorAll('h1, h2, h3').length <= 1) {
            desc = extractDescFromScope(up, title);
            if (desc) break;
          }
          up = up.parentElement;
        }
      }
      if (!desc) {
        var hWrap = (a.closest('h1, h2, h3, h4') || a);
        var nextBlock = hWrap.nextElementSibling || (hWrap.parentElement && hWrap.parentElement.nextElementSibling);
        if (nextBlock && nextBlock.querySelectorAll('h1, h2, h3').length === 0) {
          desc = extractDescFromScope(nextBlock, title);
        }
      }
      if (kicker && desc.toLowerCase() === kicker.toLowerCase()) desc = '';
      if (desc.length > 440) desc = desc.substring(0, 437) + '...';

      var score = (imgUrl ? 4 : 0) + (desc ? 2 : 0) + (kicker ? 1 : 0);
      if (!byHref[href]) {
        byHref[href] = { title: title, url: href, desc: desc, kicker: kicker, img: imgUrl, score: score };
        order.push(href);
      } else if (score > byHref[href].score) {
        byHref[href] = { title: title, url: href, desc: desc || byHref[href].desc, kicker: kicker || byHref[href].kicker, img: imgUrl || byHref[href].img, score: score };
      }
    });

    var items = order.map(function(h) {
      var it = byHref[h];
      return { title: it.title, url: it.url, desc: it.desc, kicker: it.kicker, img: it.img };
    });

    if (items.length < 4) return 'null';
    var ogSite = document.querySelector('meta[property="og:site_name"], meta[name="application-name"]');
    var h1El = document.querySelector('main h1, h1');
    var metaDescEl = document.querySelector('meta[property="og:description"], meta[name="description"], meta[name="twitter:description"]');
    var siteDesc = metaDescEl && metaDescEl.content ? metaDescEl.content.replace(/\s+/g, ' ').trim() : '';
    var pageLang = (document.documentElement.getAttribute('lang') || '').trim();
    return JSON.stringify({
      items: items,
      siteName: ogSite && ogSite.content ? ogSite.content.trim() : '',
      pageHeading: h1El ? (h1El.textContent || '').replace(/\s+/g, ' ').trim() : '',
      siteDesc: siteDesc,
      lang: pageLang
    });
  } catch (e) { return 'null'; }
})();
