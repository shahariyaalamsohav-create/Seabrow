(function() {
  try {
    if (document.documentElement.hasAttribute('data-foss-reader')) return 'ALREADY_READER';
    if ((document.contentType && document.contentType.indexOf('image/') === 0) || /\.(jpe?g|png|webp|avif|gif|svg)(\?|#|$)/i.test(window.location.pathname)) {
      return 'ALREADY_READER';
    }

    var rxBotCheck = /\b(checking your browser|just a moment|verifying (?:you are|that you are) human|one moment,? please|please wait while we verify|security check|ddos protection|browser verification|bitte warten|browser wird überprüft|sicherheitsüberprüfung|vérification de votre navigateur|un instant|verificando su navegador|un momento,? por favor|verifica del browser|attendere prego|controle van uw browser|een ogenblik geduld|sprawdzanie przeglądarki|making sure you(?:'|’)?re not a bot)\b/i;

    var isGovCms = /dwd\.de|bund\.de/i.test(window.location.hostname) ||
                   !!document.querySelector('[src*="SiteGlobals"], [href*="SiteGlobals"]');
    var ogTypeEl = document.querySelector('meta[property="og:type"]');
    var ogType = ogTypeEl && ogTypeEl.content ? ogTypeEl.content.trim().toLowerCase() : '';
    var mainEl = document.querySelector('article, main, [role="main"], .article-body') || document.body;
    var mainTextLen = mainEl.textContent.replace(/\s+/g, ' ').trim().length;

    var isGalleryIndex = /^\/(multimedia\/bilder|bildergalerie|fotostrecke|galerie)\/?(index\.html)?$/i.test(window.location.pathname);
    if (isGalleryIndex) return 'TRY_OVERVIEW';

    var isGalleryUrl = /\/(multimedia\/bilder\/.+|bildergalerie\/.+|fotostrecke\/.+|galerie\/.+)/i.test(window.location.pathname);
    var bigContentImgs = [];
    mainEl.querySelectorAll('img').forEach(function(im) {
      if (im.closest('nav, header, footer, aside, [class*="menu"], [class*="nav"]')) return;
      var s = im.currentSrc || im.src || '';
      if (!s || /\.svg(\?|$)/i.test(s)) return;
      var r = im.getBoundingClientRect();
      var w = im.naturalWidth || r.width || parseInt(im.getAttribute('width'), 10) || 0;
      var h = im.naturalHeight || r.height || parseInt(im.getAttribute('height'), 10) || 0;
      if (w >= 260 || h >= 260) bigContentImgs.push(im);
    });
    var isComicOrVisualPage = bigContentImgs.length >= 1 && mainEl.querySelectorAll('article, h2 a, h3 a').length <= 3;

    if (!isGovCms && !isGalleryUrl && !isComicOrVisualPage && mainTextLen < 1200 && typeof isProbablyReaderable === 'function' &&
        ogType && ogType !== 'article' && !isProbablyReaderable(document)) {
      return 'TRY_OVERVIEW';
    }

    var shared = window.__fossShared;
    var activeSiteRule = (shared && shared.getSiteRule) ? shared.getSiteRule(window.location.hostname) : null;

    function toAbsUrl(u) {
      if (!u || u.startsWith('data:') || u.startsWith('blob:')) return '';
      if (/upload\.wikimedia\.org\/.*\/thumb\//i.test(u)) {
        u = u.replace(/\/\d+px-([^/]+)$/i, '/800px-$1');
      }
      if (shared && shared.abs) return shared.abs(u);
      u = u.replace(/(\$\{formatId\}|%24%7BformatId%7D)/gi, '605').replace(/;jsessionid=[^?#]*/i, '');
      if (/\.cloudimg\.io\//i.test(u)) {
        u = u.replace(/([?&])width=(?:[1-9]|[1-9]\d|[12]\d\d)(?=&|$)/i, '$1width=800');
        u = u.replace(/([?&])q=\d+(?=&|$)/i, '$1q=80');
      }
      try { return new URL(u.trim(), window.location.href).href; } catch (e) { return ''; }
    }

    function normalizeImgKey(url) {
      if (shared && shared.normalizeKey) return shared.normalizeKey(url);
      return url.split(';')[0].split('?')[0].split('#')[0].replace(/,[a-f0-9]{6,12}$/i, '')
        .replace(/(_v-[a-z0-9_-]+|_w\d+[_-]r[\d.]+.*|[-_]\d{2,4}x\d{2,4})(\.[a-z0-9]+)$/i, '$2').toLowerCase();
    }

    function isBadImgUrl(u) {
      if (!u || !u.startsWith('http')) return true;
      if (/wikimedia\.org\/.*\/thumb\//i.test(u) && !/\.(svg|gif)(\?|#|$)/i.test(u)) return false;
      if (shared && shared.isBadImg) return shared.isBadImg(u, true) || shared.rx.tinyW.test(u);
      if (!u || !u.startsWith('http')) return true;
      if (/1x1|spacer|pixel|blank|transparent|logo|icon|avatar|badge|emoji|advert|sponsor|promo|author|autor|profil/i.test(u)) return true;
      if (/[?&](?:w|width|h|height|size)=(?:[1-9]|[1-9]\d|1[0-4]\d)(?:&|$)/i.test(u)) return true;
      if (/\.gif([;?#]|$)/i.test(u)) return true;
      return false;
    }

    function findAnyImgUrl(el) {
      if (shared && shared.findImg) return shared.findImg(el, true);
      return '';
    }

    var hasEmbeds = false;
    var ldImages = [];
    var searchScope = (document.querySelector('article, main, [role="main"]') || document.body).cloneNode(true);
    searchScope.querySelectorAll('aside, nav, audio, video, [class*="related"], [class*="teaser"], [class*="mehr-zum-thema"], [class*="more-topics"], [class*="author"]').forEach(function(el) { el.remove(); });
    var rawHtml = (searchScope.innerHTML || '').replace(/&quot;/g, '"').replace(/\\u002F/gi, '/').replace(/\\\//g, '/');
    var htmlMatches = rawHtml.match(/https?:\/\/[^"'\s<>\\]+\.(?:jpg|jpeg|png|webp|avif)(?:[;?][^"'\s<>\\]*)?|https?:\/\/(?:images|img|media|cdn)\.[^"'\s<>\\]+\/[a-z0-9\/,_-]+(?:\?[^"'\s<>\\]*)?/gi) || [];
    var seenLdKeys = {};
    htmlMatches.forEach(function(m) {
      var u = toAbsUrl(m);
      var k = normalizeImgKey(u);
      if (!isBadImgUrl(u) && !/miniSquare|poster|video|thumb|1x1-XS|[?&](?:w|width)=(?:50|79|160|320|488|576|656)\b/i.test(u) && !seenLdKeys[k]) {
        seenLdKeys[k] = true;
        ldImages.push(u);
      }
    });

    var ogSite = document.querySelector('meta[property="og:site_name"], meta[name="application-name"]');
    var siteName = ogSite && ogSite.content ? ogSite.content.trim() : '';
    var pageLang = (document.documentElement.getAttribute('lang') || '').trim();
    var authorVal = '', subTeaserVal = '', dwdTitle = '', hasPaywall = false;
    var authMeta = document.querySelector('meta[name="author"], meta[property="article:author"], meta[name="dc.creator"]');
    if (authMeta && authMeta.content && !authMeta.content.startsWith('http')) authorVal = authMeta.content.trim();
    if (document.querySelector('[class*="paywall"], [id*="paywall"], [data-paywall], .paid-content, .plus-content')) hasPaywall = true;
    var subEl = document.querySelector(
      'article [class*="subline"], article [class*="subtitle"], article [class*="unterzeile"], ' +
      'article [class*="vorspann"], article [class*="lead"], article [class*="abstract"], ' +
      'article [class*="standfirst"], article [class*="intro"], article [class*="summary"], ' +
      'article [class*="chapeau"], main [class*="lead"], main [class*="abstract"], ' +
      'main [class*="intro"], .article-body > p:first-of-type > strong:only-child'
    );
    if (!document.querySelector('.mw-parser-output') && subEl && subEl.textContent.trim().length >= 8 && subEl.textContent.trim().length <= 600) {
      subTeaserVal = subEl.textContent.replace(/\s+/g, ' ').trim();
    }

    // Dachzeile (Overline / Kicker) direkt vor dem <h1> erkennen, damit sie nicht als loser Absatz unter dem Titelbild landet
    var kickerText = '';
    var mainH1 = document.querySelector('article h1, main h1, [role="main"] h1, h1');
    if (mainH1) {
      var prevH1 = mainH1.previousElementSibling;
      while (prevH1 && prevH1.textContent.replace(/\s+/g, '').length === 0) {
        prevH1 = prevH1.previousElementSibling;
      }
      if (!prevH1 && mainH1.parentElement && !mainH1.parentElement.matches('article, main, body')) {
        prevH1 = mainH1.parentElement.previousElementSibling;
      }
      if (prevH1 && !prevH1.querySelector('img, figure, nav, ul, ol, h1, h2')) {
        var kt = prevH1.textContent.replace(/\s+/g, ' ').trim();
        if (kt.length >= 4 && kt.length <= 90 && !/[.!?]$/.test(kt) && kt.toLowerCase() !== siteName.toLowerCase()) {
          kickerText = kt;
        }
      }
    }

    var heroImgUrl = '', heroCaption = '';
    var firstFig = null;
    var allFigs = document.querySelectorAll('article figure, main figure, header figure, [class*="hero"] figure, [class*="lead"] figure, [class*="article"] picture, [class*="article"] figure');
    for (var fi = 0; fi < allFigs.length; fi++) {
      var candFig = allFigs[fi];
      if (candFig.closest('aside, nav, audio, video, [data-audio], [data-video], [class*="audio"], [class*="video"], [class*="player"], [class*="podcast"], [class*="broadcast"]') ||
          candFig.querySelector('audio, video, [data-audio], [data-video], [class*="audio"], [class*="video"], [class*="player"], [class*="media-player"], [aria-label*="anhören" i], [aria-label*="audio" i]')) {
        continue;
      }
      var candUrl = findAnyImgUrl(candFig);
      if (!candUrl || isBadImgUrl(candUrl) || /bevorzugte[-_]?quelle|preferred[-_]?source/i.test(candUrl)) continue;
      firstFig = candFig;
      break;
    }
    if (firstFig) {
      var fCap = firstFig.querySelector('figcaption, [itemprop="caption"], [class*="caption"], [class*="bildunterschrift"], [class*="credit"]');
      if (fCap) heroCaption = fCap.textContent.replace(/\s+/g, ' ').trim();
      var figUrl = findAnyImgUrl(firstFig);
      if (!isBadImgUrl(figUrl)) heroImgUrl = figUrl;
    }
    if (!heroImgUrl) {
      var ogImg = document.querySelector('meta[property="og:image"], meta[property="og:image:secure_url"], meta[name="twitter:image"]');
      if (ogImg && ogImg.content) {
        var candHero = toAbsUrl(ogImg.content);
        if (!isBadImgUrl(candHero)) heroImgUrl = candHero;
      }
    }
    if (!heroImgUrl && ldImages.length > 0 && !document.querySelector('.mw-parser-output')) heroImgUrl = ldImages[0];

    if (!heroCaption && heroImgUrl) {
      var hKey = normalizeImgKey(heroImgUrl);
      document.querySelectorAll('article figure, main figure, header figure, article img, main img').forEach(function(el) {
        if (heroCaption || el.closest('aside, nav, [class*="author"], [class*="related"], [class*="teaser"]')) return;
        if (normalizeImgKey(findAnyImgUrl(el)) !== hKey) return;
        var box = el.closest('figure, p, div') || el;
        var c = box.querySelector('figcaption, [itemprop="caption"], [class*="caption"], [class*="credit"], small');
        if (c && c.textContent.trim().length >= 5) { heroCaption = c.textContent.replace(/\s+/g, ' ').trim(); return; }
        var nxt = box.nextElementSibling;
        if (nxt && /^(FIGCAPTION|P|DIV|SPAN|SMALL)$/.test(nxt.tagName) && nxt.querySelectorAll('a, img, h1, h2').length <= 2) {
          var t = nxt.textContent.replace(/\s+/g, ' ').trim();
          if (t.length >= 8 && t.length <= 280) heroCaption = t;
        }
      });
    }

    if (!heroCaption) {
      var ogAlt = document.querySelector('meta[property="og:image:alt"], meta[name="twitter:image:alt"]');
      if (ogAlt && ogAlt.content && ogAlt.content.trim() !== document.title.trim()) heroCaption = ogAlt.content.trim();
    }

    if (isGovCms) {
      var h1List = document.querySelectorAll('main h1, #main h1, #content h1, article h1, h1');
      for (var hi = 0; hi < h1List.length; hi++) {
        var ht = (h1List[hi].textContent || '').replace(/\s+/g, ' ').trim();
        if (ht.length >= 6 && !/^(breadcrumb|meta[-\s]?navigation|navigationsmen[üu]|inhaltsverzeichnis|inhalt|suche|archiv|kontakt)/i.test(ht)) {
          dwdTitle = ht;
          break;
        }
      }
    }

    document.querySelectorAll('img').forEach(function(im) {
      var live = im.currentSrc || im.src || '';
      if (live.startsWith('http')) {
        im.setAttribute('data-live-src', live);
        if (im.complete && im.naturalWidth > 10) im.setAttribute('data-loaded-src', live);
      }
      var rect = im.getBoundingClientRect();
      var hasLazy = !!findAnyImgUrl(im) || !!im.closest('picture, figure, [class*="picture"], [class*="image"], [class*="media"], [class*="photo"], [class*="bild"]');
      if (!hasLazy && rect.width >= 12 && rect.height >= 12 && rect.width < 90 && rect.height < 90) im.setAttribute('data-is-icon', '1');
    });

    var docClone = document.implementation.createHTMLDocument(document.title);
    docClone.body.innerHTML = document.body.innerHTML;

    if (activeSiteRule) {
      if (activeSiteRule.keepOnly) {
        var keepEl = docClone.querySelector(activeSiteRule.keepOnly);
        if (keepEl && keepEl.textContent.trim().length > 200) {
          docClone.body.innerHTML = '';
          docClone.body.appendChild(keepEl);
        }
      }
      if (activeSiteRule.remove) {
        activeSiteRule.remove.forEach(function(sel) {
          try { docClone.querySelectorAll(sel).forEach(function(el) { el.remove(); }); } catch (e) {}
        });
      }

      if (activeSiteRule.removeText) {
        docClone.querySelectorAll('p, div, aside, section').forEach(function(el) {
          if (!el.parentNode || el.matches('article, main, body, [role="main"]')) return;
          var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
          if (txt.length >= 700) return;
          activeSiteRule.removeText.forEach(function(needle) {
            if (txt.indexOf(needle) !== -1) {
              var prev = el.previousElementSibling;
              while (prev && prev.textContent.replace(/\s+/g, '').length === 0) {
                prev = prev.previousElementSibling;
              }
              if (prev && !prev.querySelector('img, p, h1') && prev.textContent.replace(/\s+/g, ' ').trim().length <= 40) {
                prev.remove();
              }
              el.remove();
            }
          });
        });
      }
      if (activeSiteRule.cutAfterHeading) {
        var cutHeads = activeSiteRule.cutAfterHeading.map(function(s) { return s.toLowerCase(); });
        docClone.querySelectorAll('h2, h3, h4').forEach(function(h) {
          var ht = h.textContent.replace(/\s+/g, ' ').trim().toLowerCase();
          if (cutHeads.indexOf(ht) !== -1) {
            var cur = h;
            while (cur && !cur.matches('article, main, body, [role="main"]')) {
              var parent = cur.parentElement;
              while (cur) {
                var nxt = cur.nextElementSibling;
                cur.remove();
                cur = nxt;
              }
              cur = (parent && !parent.matches('article, main, body, [role="main"]') && !parent.querySelector('h1')) ? parent.nextElementSibling : null;
            }
          }
        });
      }
      if (activeSiteRule.protect) {
        activeSiteRule.protect.forEach(function(sel) {
          try {
            docClone.querySelectorAll(sel).forEach(function(el) {
              var wrap = el.closest('h2, h3, h4, p, div, span, b, strong') || el;
              if (!wrap.matches('article, main, body') && !wrap.querySelector('img, figure, h1') && wrap.textContent.trim().length < 300) {
                var pSafe = docClone.createElement('p');
                pSafe.setAttribute('data-foss-protected', '1');
                pSafe.innerHTML = wrap.innerHTML + ' FOSS_KEEP_LINK_GUARD_TEXT_DENSITY_PROTECTION_FOR_READABILITY_PARSER_DO_NOT_REMOVE';
                if (wrap.parentNode) wrap.parentNode.replaceChild(pSafe, wrap);
              }
            });
          } catch (e) {}
        });
      }
    }

    // Globaler Schutz: Inline-Links, Inline-Spans & Zeitangaben innerhalb von Fließtext-Absätzen (z.B. taz, SWR, BR24, Wikipedia) niemals löschen!
    docClone.querySelectorAll('p a, li a, blockquote a, td a, th a, p span, li span, p time, li time, blockquote time, td time, p [datetime], li [datetime]').forEach(function(inlineEl) {
      var block = inlineEl.closest('p, li, blockquote, td, th');
      if (!block) return;
      var blockLen = block.textContent.replace(/\s+/g, ' ').trim().length;
      var elLen = inlineEl.textContent.replace(/\s+/g, ' ').trim().length;
      if (elLen > 0 && blockLen > elLen + 10) {
        inlineEl.setAttribute('data-foss-inline-keep', '1');
        inlineEl.remove = function() {};
      }
    });
    docClone.querySelectorAll('audio, video, [data-audio], [data-video], [class*="audio-player"], [class*="video-player"], [class*="media-player"], [class*="ardplayer"], [class*="av-player"], [data-player], [aria-label*="Video" i], [aria-label*="Audio" i]').forEach(function(el) {
      if (el.closest('nav, header, footer, aside') || el.matches('article, main, body')) return;
      hasEmbeds = true;
      var fig = el.closest('figure');
      var targetToRemove = (fig && !fig.querySelector('p')) ? fig : el;
      var prev = targetToRemove.previousElementSibling;
      var up = targetToRemove.parentElement;
      while (!prev && up && !up.matches('article, main, body, [role="main"]') && up.textContent.replace(/\s+/g, ' ').trim().length < 220) {
        prev = up.previousElementSibling;
        up = up.parentElement;
      }
      if (prev && /^(P|DIV|SPAN|EM|I|STRONG|B)$/.test(prev.tagName) && !prev.querySelector('img, h1, h2, h3, blockquote')) {
        var pt = prev.textContent.replace(/\s+/g, ' ').trim();
        if (pt.length >= 15 && pt.length <= 220 && /:\s*$/.test(pt)) {
          prev.remove();
        }
      }
      targetToRemove.remove();
    });
    docClone.querySelectorAll('[data-is-icon="1"], svg, script, style, hr').forEach(function(el) { el.remove(); });
    docClone.querySelectorAll('nav, details, ul, ol, div, section').forEach(function(el) {
      var links = el.querySelectorAll('a[href]');
      if (links.length >= 2) {
        var anchorCount = 0;
        links.forEach(function(a) {
          var h = a.getAttribute('href') || '';
          if (h.startsWith('#') && h.length > 1) anchorCount++;
        });
        if (anchorCount / links.length >= 0.7 && el.textContent.trim().length < 1500) {
          el.setAttribute('data-keep-toc', '1');
        }
      }
    });

    docClone.querySelectorAll('span.lazy-image-placeholder, [data-class="mw-file-element"]').forEach(function(sp) {
      var u = toAbsUrl(sp.getAttribute('data-src') || sp.getAttribute('data-mw-src') || '');
      if (!u && sp.getAttribute('data-mw-srcset')) {
        u = (shared && shared.fromSrcset) ? shared.fromSrcset(sp.getAttribute('data-mw-srcset'), true) : '';
      }
      if (u && !isBadImgUrl(u) && sp.parentNode) {
        var lzImg = docClone.createElement('img');
        lzImg.setAttribute('src', u);
        if (sp.getAttribute('data-alt')) lzImg.setAttribute('alt', sp.getAttribute('data-alt'));
        sp.parentNode.replaceChild(lzImg, sp);
      }
    });

    docClone.querySelectorAll('noscript').forEach(function(ns) {
      var tmp = docClone.createElement('div');
      tmp.innerHTML = ns.textContent || ns.innerHTML;
      var bestNsUrl = findAnyImgUrl(tmp);
      if (bestNsUrl && ns.parentNode) {
        var nsImg = docClone.createElement('img');
        nsImg.setAttribute('src', bestNsUrl);
        ns.parentNode.replaceChild(nsImg, ns);
      } else {
        ns.remove();
      }
    });

    docClone.querySelectorAll('form, [class*="newsletter"], [id*="newsletter"], [data-newsletter], [class*="promo"], [class*="signup"], [class*="subscribe"], [class*="advert"], [class*="ad-slot"], [class*="ad-container"], [data-ad], [aria-label*="advertisement" i], [aria-label*="anzeige" i]').forEach(function(el) {
      var parentBlock = el.closest('p, li, blockquote, td, th');
      if (parentBlock && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      if (!el.matches('article, main, body, [role="main"]') && !el.querySelector('h1, h2') && el.querySelectorAll('p').length <= 2 && el.textContent.replace(/\s+/g, ' ').trim().length < 400) {
        el.remove();
      }
    });

    docClone.querySelectorAll('p, div, span, small, strong, b, h2, h3, h4').forEach(function(el) {
      if (!el.parentNode || el.matches('article, main, body, [role="main"]') || el.querySelector('h1, article')) return;
      var parentBlock = el.closest('p, li, blockquote, td, th');
      if (parentBlock && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 0 && txt.length <= 60 && /^[-–—•*\s]*(anzeige|werbung|sponsored(\s+content)?|advertisement|promoted|publicit[ée]|publicidad|annuncio|empfehlungen unserer partner|partnerangebote)[-–—•*:\s]*$/i.test(txt)) {
        var box = el.closest('aside, section, div');
        if (box && !box.matches('article, main, body, [role="main"]') && !box.querySelector('h1') && box.textContent.replace(/\s+/g, ' ').trim().length < 350) {
          box.remove();
        } else {
          el.remove();
        }
      }
    });

    docClone.querySelectorAll('p, div, span').forEach(function(el) {
      if (!el.parentNode || el.querySelector('p, div, h1, h2, h3')) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length < 180 && /\b(?:\d+\s*(?:sek|min|sec)\.?|verfügbar bis|available until|disponible jusqu)/i.test(txt)) {
        var prev = el.previousElementSibling;
        if (prev && /^H[2-4]$/.test(prev.tagName)) prev.remove();
        el.remove();
      }
    });

    var rxAdblockOrConsentWall = /(anmeldung zum newsletter|werbevereinbarung|newsletter bereits abonniert|jetzt .* testen|plus-inhalte|newsletter informiert sie|(online-abo|druckausgabe|digital edition|full access).*(bestellen|anmelden|subscribe|sign in)|(erschien zuerst in|am kiosk|im abo|on newsstands|print subscription)|deaktivieren sie.*adblocker|adblocker.*deaktivieren|optimieren sie ihre browsereinstellungen|benötigt javascript für wichtige funktionen|browser oder adblocker verhindert|ihr gerät erlaubt uns derzeit leider nicht|disable your ad\s?blocker|turn off your ad\s?blocker|ad\s?blocker detected|requires javascript for important functions|browser or ad\s?blocker is preventing|désactiver votre bloqueur de publicité|bloqueur de publicité détecté|desactiva tu bloqueador de anuncios|bloqueador de anuncios detectado|disattiva il tuo ad\s?blocker|checking your browser|verifying (?:you are|that you are) human|making sure you(?:'|’)?re not a bot|just a moment.*ray id|please wait while we verify|browser verification|vérification de votre navigateur|verificando su navegador|verifica del browser)/i;

    docClone.querySelectorAll('aside, section, div, dialog, [role="dialog"], [aria-modal="true"]').forEach(function(box) {
      if (!box.parentNode || box.matches('article, main, body, [role="main"]') || box.querySelector('h1, h2')) return;
      if (box.querySelectorAll('p').length > 2) return;
      var txt = (box.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 0 && txt.length < 550 && (rxAdblockOrConsentWall.test(txt) || rxBotCheck.test(txt))) {
        box.remove();
      }
    });

    docClone.querySelectorAll('[class*="teaser"], [class*="related"], [class*="more-topics"], [class*="mehr-zum-thema"], [class*="recommend"], [class*="read-also"], [class*="further-reading"], article ul, main ul').forEach(function(el) {
      if (el.matches('article, main, body') || el.closest('[data-keep-toc="1"]')) return;
      if (/lead|abstract|intro|vorspann|standfirst|chapeau|article-teaser|content-teaser/i.test(el.className || '')) return;
      var parentP = el.closest('p, li, blockquote, td, th');
      if (parentP && parentP.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      // Galerien & Bild-Slider niemals als Linkliste löschen!
      if (el.matches('[class*="gallery"], [class*="slider"], [class*="carousel"], [class*="swiper"], [data-gallery]') || el.querySelectorAll('figure, picture, [typeof*="mw:File"]').length >= 2) return;

      // Echte Aufzählungslisten im Artikeltext schützen (wenn sie keine Bilder/Teaser-Links enthalten)
      if (el.tagName === 'UL') {
        var hasTeaserLink = !!el.querySelector('a img, [class*="teaser"], [class*="linklist"], [class*="more"]');
        var items = el.querySelectorAll('li');
        var allItemsLinked = items.length > 0 && Array.prototype.every.call(items, function(li) {
          var a = li.querySelector('a');
          return a && a.textContent.trim().length >= li.textContent.trim().length * 0.6;
        });
        if (!hasTeaserLink && !allItemsLinked) return;
      }
      var links = el.querySelectorAll('a');
      var pTags = el.querySelectorAll('p');
      if (links.length >= 2 || (links.length === 1 && pTags.length === 0)) {
        el.remove();
      }
    });

    var isFeedOrOverview = docClone.querySelectorAll('article, .post, .hentry, [class*="post-outer"]').length >= 2;
    docClone.querySelectorAll('article, aside, section, div, figure, blockquote, li').forEach(function(box) {
      if (isFeedOrOverview) return;
      if (box.matches('[data-foss-protected="1"]') || box.querySelector('[data-foss-protected="1"]')) return;
      if (!box.parentNode || box.matches('main, body, [role="main"]') || box.querySelector('h1')) return;
      if (box.matches('article') && !box.parentElement.closest('article, main, [role="main"]')) return;

      // Schutz 1: Niemals löschen, wenn eine NICHT-verlinkte Artikel-Überschrift enthalten ist
      var headings = box.querySelectorAll('h2, h3, h4');
      if (headings.length > 1) return;
      if (headings.length === 1 && !headings[0].querySelector('a') && !headings[0].closest('a')) return;

      var headingLink = box.querySelector('a h2, a h3, a h4, h2 a, h3 a, h4 a');
      if (!headingLink) return;
      var fullText = box.textContent.replace(/\s+/g, ' ').trim();
      if (fullText.length < 25 || fullText.length > 900) return;

      // Schutz 2: Niemals löschen, wenn echter Fließtext (mehrere Absätze oder ein langer Absatz > 240 Zeichen) darin steckt.
      // Kurze Teaser-Anreißer (<= 240 Zeichen) innerhalb einer einzelnen Teaser-Karte mit verlinkter Überschrift dürfen dagegen entfernt werden!
      var pList = box.querySelectorAll('p');
      if (pList.length > 1) return;
      if (pList.length === 1 && !pList[0].querySelector('a') && !pList[0].closest('a') && pList[0].textContent.replace(/\s+/g, ' ').trim().length > 240) {
        return;
      }

      var hEl = headingLink.closest('h2, h3, h4') || headingLink;
      var hTextLen = hEl.textContent.replace(/\s+/g, ' ').trim().length;
      var linkTextLen = 0;
      box.querySelectorAll('a').forEach(function(a) {
        linkTextLen += a.textContent.replace(/\s+/g, ' ').trim().length;
      });

      if (hTextLen >= 20 || linkTextLen >= fullText.length * 0.30) {
        box.remove();
      }
    });

    docClone.querySelectorAll('[class*="gallery"], [class*="slider"], [class*="carousel"], [class*="swiper"], [class*="slideshow"], [data-gallery], article ul, article ol, main ul, main ol').forEach(function(gal) {
      if (!gal.parentNode || gal.closest('nav, header, footer, aside')) return;
      var slides = gal.querySelectorAll('figure, [class*="slide"], li');
      if (slides.length < 2) return;
      var frag = docClone.createDocumentFragment(), count = 0;
      slides.forEach(function(sl) {
        var u = findAnyImgUrl(sl);
        if (!u) return;
        var fig = docClone.createElement('figure'), im = docClone.createElement('img');
        im.setAttribute('src', u); fig.appendChild(im);
        var capEl = sl.querySelector('figcaption, [itemprop="caption"], [class*="caption"], [class*="text"], p');
        var capTxt = capEl ? capEl.textContent.replace(/\s+/g, ' ').trim() : '';
        if (capTxt.length > 0 && capTxt.length < 300) {
          var fc = docClone.createElement('figcaption'); fc.textContent = capTxt; fig.appendChild(fc);
        }
        frag.appendChild(fig); count++;
      });
      if (count >= 2 && gal.parentNode) gal.parentNode.replaceChild(frag, gal);
    });

    docClone.querySelectorAll('iframe').forEach(function(el) {
      var ifSrc = toAbsUrl(el.getAttribute('src') || el.getAttribute('data-src') || '');
      if (ifSrc && ifSrc.startsWith('http') && !/doubleclick|googlesyndication|adsystem|taboola|outbrain|criteo|captcha|consent/i.test(ifSrc)) hasEmbeds = true;
      el.remove();
    });

    function hasArticleText(el) {
      if (!el) return false;
      var pTags = el.querySelectorAll('p');
      for (var i = 0; i < pTags.length; i++) {
        if (pTags[i].textContent.replace(/\s+/g, ' ').trim().length >= 60) {
          return true;
        }
      }
      return false;
    }

    docClone.querySelectorAll(
      'audio, video, [class*="audio-player"], [class*="video-player"], [class*="video-wrap"], [class*="video-box"], ' +
      '[class*="video-container"], [class*="media-player"], [class*="embed-video"], [data-component*="video" i], ' +
      '[class*="podcast"], [data-audio], [data-video], [aria-label*="audio" i], [aria-label*="video" i], ' +
      '[aria-label*="listen" i], [aria-label*="anhören" i]'
    ).forEach(function(el) {
      if (el.closest('nav, header, footer, aside') || el.matches('article, main, body')) return;
      var isMediaTag = el.tagName === 'AUDIO' || el.tagName === 'VIDEO';
      var hasSrc = !!(el.getAttribute('src') || el.querySelector('source[src]'));
      if (isMediaTag && !hasSrc && !el.closest('[class*="audio"], [class*="video"], [class*="player"], [class*="podcast"]')) {
        el.remove();
        return;
      }
      hasEmbeds = true;
      var box = el.closest('figure, div, section');
      if (box && !box.matches('article, main, body') && !box.querySelector('h1, h2, h3') && !hasArticleText(box) && box.textContent.trim().length < 350) {
        box.remove();
      } else {
        el.remove();
      }
    });

    var rxCtrl = (window.__fossShared && window.__fossShared.rx && window.__fossShared.rx.playerCtrl) || /^(?:audio|video)(?:beitrag|clip)?(?:\s+(?:starten|abspielen).*)?$|^(?:listen|watch|play)(?:\s+(?:to\s+(?:this\s+)?)?(?:article|audio|video|clip))?.*$|^(?:[ée]couter|regarder|lire).*$|^(?:escuchar|ver|reproducir).*$/i;
    var rxLoad = (window.__fossShared && window.__fossShared.rx && window.__fossShared.rx.playerLoad) || /^(?:video|audio)\s*(?:lädt|wird geladen)\.{0,3}$|^loading\s*(?:video|audio)\.{0,3}$|^chargement.*$|^cargando.*$/i;

    docClone.querySelectorAll('p, div, span, strong, small, button, a, h2, h3, h4').forEach(function(el) {
      if (!el.parentNode || el.querySelector('img, p, div, h1, h2, h3')) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (rxCtrl.test(txt) || rxLoad.test(txt)) {
        hasEmbeds = true;
        var box = el.closest('figure, section, aside, div');
        if (box && !box.matches('article, main, body') && !box.querySelector('h1, h2, h3') && !hasArticleText(box) && box.textContent.replace(/\s+/g, ' ').trim().length < 350) {
          box.remove();
        } else {
          el.remove();
        }
      }
    });

    docClone.querySelectorAll('nav, footer, [role="navigation"], [role="banner"], [id*="comment"], [class*="comment"], [class*="social"], [class*="share"], [class*="breadcrumb"], [class*="related"], [class*="most-read"], [class*="mostread"], .reflist, .navbox, .catlinks, .mw-editsection').forEach(function(el) {
      if (el.closest('[data-keep-toc="1"], blockquote, figure, [class*="quote"], [class*="zitat"]')) return;
      var parentBlock = el.closest('p, li, td, th');
      if (parentBlock && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      if (!el.closest('article, main, .mw-parser-output')) {
        el.remove();
      } else if (!el.matches('article, main, body') && !el.querySelector('h1')) {
        var realBodyChars = 0;
        el.querySelectorAll('p').forEach(function(p) {
          var pt = p.textContent.replace(/\s+/g, ' ').trim();
          if (pt.length >= 80 && /[.!?]/.test(pt)) realBodyChars += pt.length;
        });
        if (realBodyChars < 200 && el.textContent.trim().length < 1500) {
          el.remove();
        }
      }
    });

    // Social-Media- & Video-Einbettungs-Platzhalter (YouTube, Instagram, X/Twitter, TikTok, Vimeo etc.) allgemein & international entfernen
    docClone.querySelectorAll('aside, section, div, figure, p').forEach(function(el) {
      if (!el.parentNode || el.matches('article, main, body, [role="main"]') || el.querySelector('h1, h2')) return;
      if (el.querySelectorAll('p').length > 4) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 0 && txt.length < 950) {
        var isConsentPlaceholder =
          (/\b(ein\s+klick\s+für\s+den\s+datenschutz|an\s+dieser\s+stelle\s+findest\s+du\s+inhalte|externe\s+inhalte\s+anzeigen|inhalte\s+von\s+(?:x|twitter|instagram|youtube|tiktok|facebook|threads|bluesky|mastodon)\s+nachgeladen|ip-adresse\s+wird\s+dabei\s+an\s+externe\s+server|soziale\s+netzwerke\s+aktivieren|datenschutzeinstellungen\s+anpassen)\b/i.test(txt)) ||
          (/\b(external\s+content|third[-\s]?party\s+content|privacy\s+settings|load\s+(?:external\s+)?content\s+from|data\s+will\s+be\s+transmitted\s+to)\b/i.test(txt) && /\b(x|twitter|instagram|youtube|tiktok|facebook|social\s+media|cookies?|consent|privacy)\b/i.test(txt)) ||
          (/\b(contenu\s+externe|paramètres\s+de\s+confidentialité|contenido\s+externo|configuración\s+de\s+privacidad|contenuto\s+esterno|impostazioni\s+sulla\s+privacy)\b/i.test(txt) && /\b(x|twitter|instagram|youtube|tiktok|facebook|consent|consentement|consentimiento|consenso)\b/i.test(txt));

        var isSocialOrVideoEmbedCard =
          txt.length < 320 &&
          (
            /^(?:social[-\s]?media[-\s]?beitrag|instagram[-\s]?beitrag|youtube[-\s]?video|tweet|post)\s+(?:auf|von|on|from|sur|en|su)\s+(?:instagram|youtube|x|twitter|tiktok|facebook|threads|bluesky|mastodon|vimeo)\b/i.test(txt) ||
            /\b(?:youtube|instagram|tiktok|vimeo|dailymotion|spotify|soundcloud|twitter|x\.com|facebook|threads|bluesky|mastodon)\s*,\s*(?:\d{1,2}[./-]\d{1,2}[./-]20\d{2}|20\d{2}-\d{1,2}-\d{1,2}|\d{1,2}\.?\s+[a-zäöüéèàâêîôûçñáíóú]+\.?\s+20\d{2}|[a-z]+\s+\d{1,2},?\s+20\d{2})/i.test(txt)
          );

        if (isConsentPlaceholder || isSocialOrVideoEmbedCard) {
          hasEmbeds = true;
          var prev = el.previousElementSibling;
          if (prev && /^H[3-5]$/.test(prev.tagName) && prev.textContent.trim().length < 100) {
            prev.remove();
          }
          el.remove();
        }
      }
    });

    // Programm-, Ausstrahlungs- & Google-Preferred-Source-Hinweise allgemein & international entfernen
    docClone.querySelectorAll('aside, section, div, p, ul').forEach(function(el) {
      if (!el.parentNode || el.matches('article, main, body, [role="main"]') || el.querySelector('h1, h2, h3')) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 0 && txt.length < 400) {
        var hasBroadcastLabel = /\b(dieses\s+thema\s+im\s+programm|im\s+tv[-\s]?programm|aus\s+der\s+sendung|sendetermin|broadcast\s+schedule|aired\s+on|diffus[ée]\s+dans|emitido\s+en|trasmesso\s+in)\b/i.test(txt);
        var hasProgramPipeMeta = /\|[^|]{2,40}\|\s*\d{1,2}[./-]\d{1,2}[./-]\d{2,4}\s*\|\s*\d{1,2}[:.]\d{2}/.test(txt);
        var hasGoogleSourcePromo = /\bgoogle\b/i.test(txt) && /\b(bevorzugt|preferred\s+source|source\s+pr[ée]f[ée]r[ée]e|fuente\s+preferida|fonte\s+preferita|voorkeursbron)\b/i.test(txt) && (el.tagName === 'P' || /\b(aktivieren|mehr\s+erfahren|anzeigen|activate|learn\s+more|add|activer|en\s+savoir\s+plus|activar|attiva)\b/i.test(txt));
        if (hasBroadcastLabel || hasProgramPipeMeta || hasGoogleSourcePromo) {
          el.remove();
        }
      }
    });

    // Redaktions-, Debatten-, Newsletter- und Spenden-/Unterstützungs-Boxen im Text allgemein & international entfernen
    docClone.querySelectorAll('section, div, aside').forEach(function(el) {
      if (!el.parentNode || el.matches('article, main, body, [role="main"]') || el.querySelector('h1')) return;
      if (el.querySelectorAll('p').length > 6) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 0 && txt.length < 1400) {
        var isEditorialPromoBox =
          /\b(freie presse|unabhängige(?:n|r)? journalismus|kostenlos(?:es)? probeabo|jetzt (?:kostenlos )?(?:testen|ausprobieren)|inhaltlichen fehler melden|fehler in diesem artikel melden|schreiben sie uns ihre meinung|diskutieren sie mit|free press|independent journalism|free trial|try .* for free|report an error|spot(?:ted)? an error|corrections?|send us your (?:thoughts|feedback)|join the discussion|presse libre|journalisme indépendant|essai gratuit|signaler une erreur|prensa libre|periodismo independiente|prueba gratuita|reportar un error|stampa libera|giornalismo indipendente|prova gratuita|segnala un errore)\b/i.test(txt) &&
          /\b(abo|abonnement|spende|beitrag|unterstütz\w*|redaktion|leser\w*|kommentar\w*|subscribe|subscription|trial|donat\w*|contribut\w*|support\w*|editorial|readers?|abonnement|essai|soutien|lecteurs|suscripci[óo]n|prueba|apoyo|lectores|abbonamento|prova|sostegno|lettori)\b/i.test(txt) &&
          !el.querySelector('h2');

        var isDonationPitchBox =
          /\b(spende\s+statt\s+paywall|uns\s+fehlen\s+noch|wir\s+brauchen\s+(?:deine|ihre)\s+(?:hilfe|unterstützung)|(?:deine|ihre)\s+spende\s+macht\s+das\s+möglich|jetzt\s+spenden|spende\s+per\s+(?:überweisung|paypal)|unterstütz(?:en\s+sie|e\s+uns)|unabhängigen\s+journalismus|wenn\s+(?:ihnen|dir)\s+(?:unser|dieser)\s+artikel\s+gefallen\s+hat|unsere\s+arbeit\s+unterstützen|spenden\s+sie\s+für|support\s+(?:our|independent)\s+journalism|we\s+need\s+your\s+(?:help|support)|your\s+(?:donation|contribution)\s+makes|donate\s+now|chip\s+in|if\s+you\s+(?:enjoyed|found)\s+this\s+article|fund\s+our\s+journalism|contribute\s+to\s+our\s+journalism|make\s+a\s+contribution|soutenez\s+(?:notre|un)\s+journalisme|nous\s+avons\s+besoin\s+de\s+votre\s+(?:aide|soutien)|faire\s+un\s+don|si\s+cet\s+article\s+vous\s+a\s+plu|apoya\s+nuestro\s+periodismo|necesitamos\s+tu\s+(?:ayuda|apoyo)|haz\s+una\s+donaci[óo]n|si\s+te\s+ha\s+gustado\s+este\s+art[íi]culo|sostieni\s+il\s+nostro\s+giornalismo|abbiamo\s+bisogno\s+del\s+tuo\s+(?:aiuto|sostegno)|fai\s+una\s+donazione)\b/i.test(txt) &&
          (/\b(journalismus|arbeit|hilfe|beitrag|spende\w*|euro|€|\$|£|unterstütz\w*|redaktion|paypal|überweisung|journalism|work|help|contribut\w*|donat\w*|support\w*|independent|journalisme|travail|aide|don|periodismo|trabajo|ayuda|donaci[óo]n|giornalismo|lavoro|aiuto|donazione)\b/i.test(txt));

        var isInlineNewsletterBox =
          /\b(newsletter|postfach|inbox|briefing|digest|bolet[íi]n)\b/i.test(txt) &&
          /\b(abonnier\w*|anmeld\w*|eintrag\w*|subscribe|sign\s*up|get\s+it|delivered|s'inscrire|recevoir|suscr[íi]bete|recibe|iscriviti|ricevi)\b/i.test(txt) &&
          txt.length < 450;

        var isSubscriptionPromoBox =
          /\b(\d+\s*(?:monate|wochen|ausgaben|tage|months?|weeks?|issues?|days?|mois|semaines?|num[ée]ros?|meses|semanas|ediciones?|mesi|settimane|maanden|weken)\s+(?:für\s+nur|ab|for\s+only|from|pour\s+seulement|por\s+solo|a\s+soli|voor\s+slechts)\s+[\d.,]+|(?:gedruckte\s+zeitung|epaper|e-paper|print\s+edition|digital\s+edition|digital\s+access|unlimited\s+access|full\s+access|[ée]dition\s+num[ée]rique|acc[èe]s\s+illimit[ée]|edici[óo]n\s+digital|acceso\s+ilimitado|edizione\s+digitale|accesso\s+illimitato|digitaal\s+abonnement)|(?:jetzt\s+(?:kennenlernen|ausprobieren|testen|abonnieren|sichern)|try\s+(?:now|today|for\s+free)|start\s+(?:your\s+)?(?:free\s+)?trial|subscribe\s+(?:now|today)|essayez\s+maintenant|abonnez[-\s]vous|pru[ée]balo\s+ahora|suscr[íi]bete\s+ahora|prova\s+ora|abbonati\s+ora|probeer\s+nu|abonneer\s+nu))\b/i.test(txt) &&
          /(?:euro|€|\$|£|¥|chf|sek|nok|dkk|pln|\b(?:abo\w*|zeitung|wochenzeitung|magazin|journalismus|subscri\w*|trial|newspaper|magazine|journalism|abonnement\w*|journal|presse|suscripci[óo]n|peri[óo]dico|abbonamento|giornale|krant|tijdschrift)\b)/i.test(txt) &&
          txt.length < 1100;

        if (isEditorialPromoBox || isDonationPitchBox || isInlineNewsletterBox || isSubscriptionPromoBox) {
          el.remove();
        }
      }
    });

    var rawSharedEndCut = (shared && shared.rx && shared.rx.endCut);
    var baseEndCut = /^(mehr zum thema|weitere\s+(themen|berichte\w*|artikel|beitr[äa]ge|meldungen|nachrichten|videos|audios|infos|informationen)\b|themen|kommentare|leserkommentare|\d+\s*kommentare|meistkommentiert|meistgelesen|auch interessant|lesen sie auch|mehr aus dem web|empfehlungen|empfohlenes\s+video|video[-\s]?empfehlung|feedback(\s+kommentieren)?|inhaltlichen fehler melden|gemeinsam für freie presse|dieses\s+thema\s+im\s+programm|related(\s+(articles|stories|topics|posts|coverage|video))?|more\s+(on\s+this|stories|articles|reports|news|videos|about)\b|topics|tags|(reader\s+)?comments|leave a (comment|reply)|\d+\s*comments|most\s*(read|commented|popular)|read\s*(also|more|next)|recommended(\s+video)?|featured\s+video|from the web|sur le même sujet|vid[ée]o\s+recommand[ée]e|autres\s+(articles|sujets|reportages)\b|commentaires|lire aussi|temas relacionados|v[íi]deo\s+recomendado|m[áa]s\s+(noticias|art[íi]culos|reportajes)\b|comentarios|leer también)\b/i;
    var endSectionRegex = { test: function(s) { return (rawSharedEndCut && rawSharedEndCut.test(s)) || baseEndCut.test(s); } };

    function hasRemainingArticleBody(startEl) {
      var artRoot = startEl.closest('article, main, [role="main"]') || docClone.body;
      var allPs = artRoot.querySelectorAll('p');
      var longFollowingPs = 0;
      for (var i = 0; i < allPs.length; i++) {
        var p = allPs[i];
        if (startEl.contains(p) || p.closest('aside, nav, footer, [class*="teaser"], [class*="related"]')) continue;
        if (startEl.compareDocumentPosition(p) & Node.DOCUMENT_POSITION_FOLLOWING) {
          if (!p.querySelector('a') && p.textContent.replace(/\s+/g, ' ').trim().length >= 120) {
            longFollowingPs++;
          }
        }
      }
      return longFollowingPs >= 2;
    }

    docClone.querySelectorAll('h1, h2, h3, h4, h5, p, div, span, strong').forEach(function(el) {
      if (!el.parentNode || el.closest('[data-keep-toc="1"]') || el.matches('article, main, body')) return;
      var parentBlock = el.closest('p, li, blockquote, td, th');
      if (parentBlock && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      if (el.querySelector('p, div, h1, h2, h3, article') || el.children.length > 2) return;
      var txt = el.textContent.replace(/\s+/g, ' ').trim();
      if (txt.length >= 4 && txt.length <= 65 && endSectionRegex.test(txt)) {
        var isHardEndHeading = /^H[2-4]$/.test(el.tagName) && /(?:videos?|vid[ée]os?|v[íi]deos?|podcasts?|meistgelesen|most\s+read|beliebte(?:sten)?|most\s+popular|mehr\s+zum\s+thema|related\s+articles)/i.test(txt);
        if (!isHardEndHeading && hasRemainingArticleBody(el)) {
          var inlineBox = el.closest('aside, section, div');
          if (inlineBox && !inlineBox.matches('article, main, body, [role="main"]') && inlineBox.querySelectorAll('p').length <= 2 && inlineBox.textContent.trim().length < 400) {
            inlineBox.remove();
            return;
          }
          // Falls kein umschließender Container da ist (wie bei GMX): Label + direkte Video-Überschrift + Credit entfernen
          var nxt1 = el.nextElementSibling;
          while (nxt1 && nxt1.textContent.replace(/\s+/g, '').length === 0) nxt1 = nxt1.nextElementSibling;
          if (nxt1 && /^H[2-4]$/.test(nxt1.tagName) && nxt1.textContent.trim().length < 140) {
            var nxt2 = nxt1.nextElementSibling;
            while (nxt2 && nxt2.textContent.replace(/\s+/g, '').length === 0) nxt2 = nxt2.nextElementSibling;
            if (nxt2 && !nxt2.querySelector('img') && nxt2.textContent.trim().length < 80 && /^(?:©|foto|bild|quelle|video)\b/i.test(nxt2.textContent.trim())) {
              nxt2.remove();
            }
            nxt1.remove();
          }
          el.remove();
          return;
        }
        var cur = el;
        while (cur && !cur.matches('article, main, body, [role="main"]')) {
          var parent = cur.parentElement;
          while (cur) {
            var next = cur.nextElementSibling;
            cur.remove();
            cur = next;
          }
          cur = (parent && !parent.matches('article, main, body, [role="main"]') && !parent.querySelector('h1')) ? parent.nextElementSibling : null;
        }
      }
    });

    if (isGovCms) {
      docClone.querySelectorAll('figure, .picture, [class*="image-container"], [class*="media-box"], [class*="picture-box"]').forEach(function(box) {
        if (box.closest('nav, header, footer, aside') || box.matches('article, main, #content, body') || box.querySelectorAll('img').length !== 1) return;
        var img = box.querySelector('img');
        if (!img) return;
        var srcCheck = findAnyImgUrl(box) || findAnyImgUrl(img);
        if (isBadImgUrl(srcCheck)) return;

        var cap = box.querySelector('figcaption, [itemprop="caption"], [class*="caption"], [class*="bildunterschrift"], [class*="credit"]');
        var capTxt = cap ? cap.textContent.replace(/\s+/g, ' ').trim() : '';
        if (!capTxt) {
          var cloneBox = box.cloneNode(true);
          cloneBox.querySelectorAll('img, picture, a, span, button').forEach(function(n) {
            if (/^zoom$/i.test(n.textContent.trim())) n.remove();
          });
          capTxt = cloneBox.textContent.replace(/\s+/g, ' ').trim();
        }
        capTxt = capTxt.replace(/(?:^|\s+)(?:zoom(?:\s+in)?|bild\s+vergrößern|vergrößern|vollbild|enlarge|zoomer|agrandir|ampliar|ingrandisci)\s*$/i, '').trim();

        var pWrap = docClone.createElement('p');
        pWrap.setAttribute('data-keep-fig', '1');
        var newImg = docClone.createElement('img');
        newImg.setAttribute('src', srcCheck);
        pWrap.appendChild(newImg);
        if (capTxt.length >= 5 && capTxt.length <= 450) {
          var capSpan = docClone.createElement('span');
          capSpan.setAttribute('data-keep-cap', '1');
          capSpan.textContent = capTxt;
          pWrap.appendChild(capSpan);
        }
        var target = (box.parentElement && box.parentElement.tagName === 'P' && box.parentElement.textContent.trim().length <= capTxt.length + 10) ? box.parentElement : box;
        target.replaceWith(pWrap);
      });
    } else {
      docClone.querySelectorAll('figure, [class*="image-container"], [class*="media-box"], [class*="picture-box"]').forEach(function(box) {
        var img = box.querySelector('img, picture');
        if (!img) return;
        var cap = box.querySelector('figcaption, [itemprop="caption"], [class*="caption"], [class*="bildunterschrift"], [class*="credit"]');
        if (cap && cap.tagName !== 'FIGCAPTION') {
          var txt = cap.textContent.replace(/\s+/g, ' ').trim();
          if (txt.length >= 5 && txt.length <= 350) {
            var fc = docClone.createElement('figcaption');
            fc.textContent = txt;
            cap.replaceWith(fc);
          }
        }
      });
    }

    // Zitate mit eingebautem Porträtfoto (z. B. WDR/ARD-Zitatkarten) vor der Bild-Ersetzung trennen,
    // damit weder das Zitat noch der nachfolgende Artikeltext verloren geht!
    docClone.querySelectorAll('figure, [class*="quote"], [class*="zitat"]').forEach(function(qBox) {
      if (!qBox.parentNode || qBox.closest('nav, header, footer, aside') || qBox.matches('article, main, body')) return;
      var innerBq = qBox.querySelector('blockquote');
      var innerImg = qBox.querySelector('img, picture');
      if (innerBq && innerImg && qBox.querySelectorAll('p').length <= 3) {
        var clonedBq = innerBq.cloneNode(true);
        innerBq.remove();
        var capEl = qBox.querySelector('figcaption, cite, footer, [class*="author"], [class*="speaker"]');
        if (capEl && !clonedBq.querySelector('cite, footer')) {
          var cCopy = docClone.createElement('cite');
          cCopy.textContent = capEl.textContent.replace(/\s+/g, ' ').trim();
          clonedBq.appendChild(cCopy);
          capEl.remove();
        }
        qBox.parentNode.insertBefore(clonedBq, qBox.nextSibling);
      }
    });

    docClone.querySelectorAll('figure, blockquote, [class*="quote"], [class*="zitat"]').forEach(function(qEl) {
      if (!qEl.parentNode || qEl.closest('nav, header, footer, aside, blockquote') || qEl.matches('article, main, body')) return;
      if (qEl.querySelector('img, picture')) return;
      var bqInner = qEl.tagName === 'BLOCKQUOTE' ? qEl : qEl.querySelector('blockquote');
      if (!bqInner && !/quote|zitat/i.test(qEl.className || '')) return;

      var quoteText = (bqInner ? bqInner.textContent : qEl.textContent).replace(/\*{2,}/g, '').replace(/\s+/g, ' ').trim();
      var authorText = '';

      var cap = qEl.querySelector('figcaption, cite, footer, [class*="author"], [class*="byline"], [class*="source"], [class*="speaker"], small');
      if (!cap && qEl !== bqInner) {
        var subPs = qEl.querySelectorAll('p');
        if (subPs.length >= 2) {
          var firstBody = subPs[subPs.length - 2].textContent.replace(/\s+/g, ' ').trim();
          var candCap = subPs[subPs.length - 1].textContent.replace(/\s+/g, ' ').trim();
          var cleanSubCap = candCap.replace(/^[–—-]\s*/, '').trim();
          var isNamedSpeakerSub = /^[A-ZÄÖÜ][a-zäöüß-]+(?:\s+(?:von|de|del|van|der|zu|[A-ZÄÖÜ][a-zäöüß-]+)){1,3}(?:\s*[,(–—-]\s*.+)?$/.test(cleanSubCap);
          if (/^[–—-]\s*\S/.test(candCap) || /[.!?…„“"»«’']$/.test(firstBody) || isNamedSpeakerSub) {
            cap = subPs[subPs.length - 1];
          }
        }
      }
      if (cap && cap !== bqInner && cap !== qEl) {
        var rawCap = cap.textContent.replace(/\s+/g, ' ').trim();
        authorText = rawCap.replace(/^[–—-„“"]\s*/g, '').trim();
        if (quoteText.endsWith(rawCap)) {
          quoteText = quoteText.slice(0, -rawCap.length).trim();
        } else if (quoteText.endsWith(authorText)) {
          quoteText = quoteText.slice(0, -authorText.length).trim();
        }
      }

      var nxt = qEl.nextElementSibling;
      while (nxt && nxt.textContent.replace(/\s+/g, '').length === 0) nxt = nxt.nextElementSibling;
      if (!authorText && nxt && /^(P|DIV|SPAN|SMALL|CITE|FIGCAPTION|FOOTER)$/.test(nxt.tagName) && !nxt.querySelector('img, blockquote, h1, h2, h3')) {
        var nTxt = nxt.textContent.replace(/\s+/g, ' ').trim();
        if (nTxt.length >= 3 && nTxt.length <= 130 && !/[.!?]$/.test(nTxt) && nTxt.split(' ').length <= 16) {
          authorText = nTxt.replace(/^[–—-]\s*/, '').trim();
          nxt.remove();
        }
      }

      if (quoteText.length >= 15 && quoteText.length <= 1200 && qEl.querySelectorAll('a').length <= 1) {
        var bq = docClone.createElement('blockquote');
        var p = docClone.createElement('p');
        p.textContent = authorText && authorText.length < 130 ? (quoteText + ' QUOTE_CITE_SPLIT::' + authorText) : quoteText;
        bq.appendChild(p);
        qEl.replaceWith(bq);
      }
    });

    docClone.querySelectorAll('picture, figure, [class*="image-wrapper"], [class*="img-wrap"], [class*="media"]').forEach(function(box) {
      var imgs = box.querySelectorAll('img');
      if (box.tagName !== 'PICTURE' && imgs.length < 2) return;
      if (box.querySelectorAll('figcaption').length > 1) return;

      var u = findAnyImgUrl(box);
      if (u && box.parentNode) {
        var im = docClone.createElement('img');
        im.setAttribute('src', u);
        var origImg = box.querySelector('img[alt]:not([alt=""])');
        if (origImg) im.setAttribute('alt', origImg.getAttribute('alt'));

        if (box.tagName === 'PICTURE') {
          box.parentNode.replaceChild(im, box);
        } else {
          imgs.forEach(function(oldIm) { oldIm.remove(); });
          box.querySelectorAll('source').forEach(function(s) { s.remove(); });
          box.insertBefore(im, box.firstChild);
        }
      }
    });

    docClone.querySelectorAll('img').forEach(function(img) {
      var isMath = img.className && img.className.indexOf('mwe-math') !== -1;
      var bestSrc = findAnyImgUrl(img.parentElement) || findAnyImgUrl(img);
      if (!bestSrc && img.closest('figure, picture, article, main')) {
        var rawFallback = toAbsUrl(img.currentSrc || img.getAttribute('src') || '');
        if (rawFallback && !(shared && shared.isBadImg(rawFallback, true))) {
          bestSrc = rawFallback.replace(/([?&](?:w|width)=)(?:[1-9]|[1-9]\d|[12]\d\d)(?=&|$)/i, '$1800');
        }
      }

      var parentLink = img.closest('a[href]');
      var isExternalAdLink = false;
      if (parentLink && !isGovCms) {
        try {
          var linkUrl = new URL(parentLink.getAttribute('href'), window.location.href);
          var pageRoot = window.location.hostname.split('.').slice(-2).join('.');
          var linkRoot = linkUrl.hostname.split('.').slice(-2).join('.');
          if (linkRoot && linkRoot !== pageRoot && !/wikimedia\.org$/i.test(linkRoot) && !/\.(jpe?g|png|webp|avif)$/i.test(linkUrl.pathname)) {
            isExternalAdLink = true;
          }
        } catch (e) {}
      }

      if (isBadImgUrl(bestSrc) || isExternalAdLink || (!isMath && /\.(svg|gif)(\?|#|$)/i.test(bestSrc))) {
        if (isExternalAdLink && parentLink && parentLink.textContent.trim().length < 20) {
          parentLink.remove();
        } else {
          img.remove();
        }
        return;
      }

      img.setAttribute('src', bestSrc);
      if (isMath) img.setAttribute('data-inline', '1');
      img.removeAttribute('width'); img.removeAttribute('height'); img.removeAttribute('style'); img.removeAttribute('srcset'); img.removeAttribute('data-srcset'); img.removeAttribute('loading');
    });

    var pubDateRaw = '', modifiedDateRaw = '';
    var metaDate = document.querySelector('meta[property="article:published_time"], meta[name="pubdate"], meta[name="date"], meta[itemprop="datePublished"]');
    if (metaDate && metaDate.content) pubDateRaw = metaDate.content.trim();
    var metaMod = document.querySelector('meta[property="article:modified_time"], meta[name="last-modified"], meta[itemprop="dateModified"]');
    if (metaMod && metaMod.content) modifiedDateRaw = metaMod.content.trim();
    if (!pubDateRaw) {
      var timeEl = document.querySelector('article time[datetime], main time[datetime], time[datetime]');
      if (timeEl) pubDateRaw = (timeEl.getAttribute('datetime') || timeEl.textContent || '').trim();
    }
    var rxDateLabelWords = '(?:datum|date|stand|veröffentlicht|erstellt|aktualisiert|published|posted|created|updated|date\\s+de\\s+publication|publié(?:\\s+le)?|fecha|publicado(?:\\s+el)?|data|pubblicato|gepubliceerd|data\\s+publikacji|opublikowano|publicerad)';

    if (!pubDateRaw) {
      var dateCandEls = document.querySelectorAll('main p, main div, main span, article p, article div, article span, #content p, #content div');
      for (var di = 0; di < dateCandEls.length; di++) {
        var dTxt = (dateCandEls[di].textContent || '').replace(/\s+/g, ' ').trim();
        var mDate = dTxt.match(new RegExp('^' + rxDateLabelWords + '\\s*:?\\s*(\\d{1,2}[./-]\\d{1,2}[./-]20\\d{2}|20\\d{2}-\\d{1,2}-\\d{1,2}|\\d{1,2}\\.?\\s+[a-zäöüéèàâêîôûçñáíóú]+\\.?\\s+20\\d{2}|[a-z]+\\s+\\d{1,2},?\\s+20\\d{2})', 'i'));
        if (mDate && dTxt.length <= 65) {
          pubDateRaw = mDate[1];
          break;
        }
      }
    }

    docClone.querySelectorAll('img').forEach(function(im) {
      var altTxt = (im.getAttribute('alt') || '') + ' ' + (im.className || '');
      if (/avatar|author|autor|profil/i.test(altTxt) || im.closest('[class*="author"], [class*="byline"], [class*="avatar"], [rel="author"]')) {
        im.remove();
      }
    });

    // Autoren-Container und doppelte Byline-Blöcke (inkl. Autoren-Links & Ortszeilen) entfernen
    docClone.querySelectorAll('[class*="author"], [class*="byline"], [class*="autor"], [rel="author"], [itemprop="author"], a[href*="/autor/"], a[href*="/author/"], a[href*="/redaktion/"], a[href*="/!a"]').forEach(function(el) {
      if (el.closest('blockquote, figure, [class*="quote"], [class*="zitat"]')) return;
      var inlineParent = el.closest('p, li, td, th');
      if (inlineParent && inlineParent.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 15) return;
      // Wenn es ein einzelner Autoren-Link ist, nimm seinen direkten umschließenden Container (falls kurz)
      var target = el;
      if (el.tagName === 'A' && el.parentElement && !el.parentElement.matches('article, main, body, [role="main"]') && el.parentElement.textContent.replace(/\s+/g, ' ').trim().length < 150) {
        target = el.parentElement;
      }
      if (target.matches('article, main, body, [role="main"]') || target.querySelector('h1, h2, h3')) return;

      var longP = false;
      target.querySelectorAll('p').forEach(function(p) {
        if (p.textContent.replace(/\s+/g, ' ').trim().length > 100) longP = true;
      });
      if (!longP && target.textContent.replace(/\s+/g, ' ').trim().length < 250) {
        // Falls direkt davor eine kurze Ortsangabe steht (z. B. "Aus Wien" / "From London"), diese auch mitnehmen
        var prev = target.previousElementSibling;
        if (prev && !prev.querySelector('img, h1, h2, h3') && /^(aus|from|de|da)\s+[A-ZÄÖÜ][a-zäöüßA-ZÄÖÜ\s-]{2,30}$/i.test(prev.textContent.replace(/\s+/g, ' ').trim())) {
          prev.remove();
        }
        target.remove();
      }
    });

    var contentRoot = docClone.querySelector('article, main, [role="main"]') || docClone.body;
    contentRoot.querySelectorAll('table.infobox, table.vcard, table.float-right, table.wikitable').forEach(function(tbl) {
      var figs = tbl.querySelectorAll('figure, [typeof*="mw:File"]');
      if (figs.length > 0 && tbl.querySelectorAll('tr').length <= 6) {
        var capEl = tbl.querySelector('caption, th');
        var capTxt = capEl ? capEl.textContent.replace(/\s+/g, ' ').trim() : '';
        figs.forEach(function(f) {
          if (capTxt && !f.querySelector('figcaption')) {
            var fc = docClone.createElement('figcaption');
            fc.textContent = capTxt;
            f.appendChild(fc);
          }
          tbl.parentNode.insertBefore(f, tbl);
        });
        tbl.remove();
      }
    });
    var ldFallbackIdx = 0;
    var savedFigs = [];

    contentRoot.querySelectorAll('a-inline-ad, [data-ad-type], [data-slot], [id*="ad-slot"], [id*="inline-ad"]').forEach(function(adEl) {
      adEl.remove();
    });

    contentRoot.querySelectorAll('figure, picture, .ts-picture, [typeof*="mw:File"], .thumbinner, [class*="image-container"], [class*="media-box"], [class*="picture-box"], img').forEach(function(box) {
      if (!box.parentNode) return;
      if (box.tagName !== 'IMG' && (box.matches('article, main, [role="main"], body') || box.querySelector('h1, h2, h3, article, main') || box.querySelectorAll('p').length > 1 || box.textContent.replace(/\s+/g, ' ').trim().length > 400)) return;
      if (box.closest('[class*="advert"], [class*="ad-"], [class*="inline-ad"], [class*="promo"], [class*="banner"], [data-ad], [data-google-query-id]')) {
        box.remove();
        return;
      }
      if (box.closest('nav, header, footer, aside, [class*="teaser"], [class*="related"], [class*="author"], [class*="avatar"], [class*="person"]')) return;
      if (box.closest('[class*="audio"], [class*="video"], [class*="player"], [data-video], [data-audio]')) {
        box.remove();
        return;
      }
      if (box.className && box.className.indexOf('mwe-math') !== -1) return;
      if (box.tagName !== 'FIGURE' && box.closest('figure, .ts-picture, [data-foss-fig]')) return;

      var wrapLink = box.closest('a[href]');
      var smallCard = box.closest('figure, aside, section, div');
      if (!wrapLink && smallCard && !smallCard.matches('article, main, [role="main"], body') && smallCard.querySelectorAll('p').length === 0 && smallCard.textContent.replace(/\s+/g, ' ').trim().length < 220) {
        var siblingLinks = smallCard.querySelectorAll('a[href]');
        if (siblingLinks.length === 1 && !siblingLinks[0].closest('p, li, blockquote, td, th')) wrapLink = siblingLinks[0];
      }
      if (wrapLink) {
        var wHref = (wrapLink.getAttribute('href') || '').toLowerCase();
        var wAlt = ((box.tagName === 'IMG' ? box.getAttribute('alt') : (box.querySelector('img') && box.querySelector('img').getAttribute('alt'))) || '').toLowerCase();
        var isImgFileLink = /\.(jpe?g|png|webp|avif)(\?|#|$)/i.test(wHref) || /\/(?:wiki\/)?(?:datei|file|immagine|fichier|archivo|bestaand|plik|special:filepath):/i.test(wHref) || wrapLink.classList.contains('mw-file-description') || wrapLink.classList.contains('image');
        var isTrackingOrPromoUrl = /(?:[?&](?:utm_|campaign|affiliate|ref|partner|ad_id|adid|banner|wt_mc|pk_campaign)=|\/(?:abo|subscribe|subscription|shop|store|promo|deals|sponsor|partner|newsletter|plus|pro|webinar|event|akademie|academy)\/)/i.test(wHref);
        var isAdLabelOrCta = /\b(?:anzeige|werbung|sponsored|advertisement|promoted|publicit[ée]|publicidad|annuncio|jetzt\s+(?:entdecken|testen|abonnieren|sichern|bestellen|kaufen|anmelden)|(?:discover|learn|read|find\s+out|try|buy|order|subscribe|register|get\s+started)\s+(?:now|more)|d[ée]couvrir|s'abonner|descubre|suscr[íi]bete)\b/i.test(wAlt);
        if (!isImgFileLink || isTrackingOrPromoUrl || isAdLabelOrCta) {
          var adBox = wrapLink.closest('figure, aside, section, div');
          if (adBox && !adBox.matches('article, main, [role="main"], body') && !adBox.querySelector('h1, h2') && adBox.textContent.replace(/\s+/g, ' ').trim().length < 280) {
            adBox.remove();
          } else {
            wrapLink.remove();
          }
          return;
        }
      }

      var rxFeedbackLink = /(?:\b(?:feedback|fanpost|leserpost|reaktionen|leserbriefe|kommentare|zuschriften|bezug|zu\s+dem\s+artikel|zum\s+artikel|reactions|fan\s*mail|comments|regarding|about\s+the\s+article|r[ée]actions|reacciones|reazioni)\s*(?:zu|auf|zum|zur|über|to|on|about|sur|a|su)\b|[:"]\s*$)/i;
      var capEl = box.querySelector ? box.querySelector('figcaption, .thumbcaption, [itemprop="caption"], [class*="caption"], [class*="bildunterschrift"], [class*="credit"], [class*="legend"], .tr-caption, .wp-caption-text') : null;
      var capTxt = capEl ? capEl.textContent.replace(/\s+/g, ' ').trim() : '';
      if (rxFeedbackLink.test(capTxt)) capTxt = '';

      var imgWithTitle = box.tagName === 'IMG' ? box : (box.querySelector ? box.querySelector('img[title]') : null);
      var titleCap = imgWithTitle ? (imgWithTitle.getAttribute('title') || '').replace(/\s+/g, ' ').trim() : '';
      if (!capTxt && titleCap.length >= 12 && !/^sendungsbild\b/i.test(titleCap)) {
        capTxt = titleCap;
      }

      // Blogger/WordPress-Tabellen- oder Wrapper-Captions prüfen (z. B. <table class="tr-caption-container"> oder <div class="separator"> + <div class="tr-caption">)
      var outerCapWrap = box.closest('table.tr-caption-container, [class*="caption-container"], [class*="wp-caption"]');
      if (!capTxt && outerCapWrap) {
        var outerCapEl = outerCapWrap.querySelector('.tr-caption, .wp-caption-text, [class*="caption"]');
        if (outerCapEl) {
          var oTxt = outerCapEl.textContent.replace(/\s+/g, ' ').trim();
          if (oTxt.length >= 5 && oTxt.length < 350) {
            capTxt = oTxt;
            outerCapEl.remove();
            box = outerCapWrap;
          }
        }
      }

      var candidates = [box.nextElementSibling];
      var upEl = box.parentElement;
      for (var upStep = 0; upStep < 5 && upEl && !upEl.matches('article, main, [role="main"], body'); upStep++) {
        if (upEl.textContent.replace(/\s+/g, ' ').trim().length <= 320) {
          candidates.push(upEl.nextElementSibling);
        }
        upEl = upEl.parentElement;
      }
      for (var ci = 0; ci < candidates.length; ci++) {
        var nxt = candidates[ci];
        while (nxt && (nxt.textContent.replace(/\s+/g, '').length === 0 || (nxt.tagName === 'IMG' && /\/14\/|1x1/i.test(nxt.getAttribute('src') || '')))) {
          var skip = nxt;
          nxt = nxt.nextElementSibling;
          if (skip.tagName === 'IMG') skip.remove();
        }
        if (nxt && /^(P|DIV|SPAN|FIGCAPTION|SMALL|EM|I)$/.test(nxt.tagName) && !nxt.querySelector('img, picture, h1, h2, h3')) {
          var nTxt = nxt.textContent.replace(/\s+/g, ' ').trim();
          var isCaptionClass = /caption|bildunterschrift|legend|credit|subline/i.test(nxt.className || '');
          var hasCreditPipe = /\|\s*(ARD|dpa|AFP|Reuters|AP|imago|picture alliance|Getty|SRF|SWR|WDR|NDR|BR|MDR|HR|RBB)/i.test(nTxt);
          var isSrfLegend = /^legende\s*:/i.test(nTxt);
          var matchesTitleCap = capTxt && nTxt.length >= 15 && capTxt.toLowerCase().indexOf(nTxt.toLowerCase().slice(0, 30)) !== -1;
          var allowAutoCap = !(activeSiteRule && activeSiteRule.noAutoCaption);
          var isShortStandaloneCaption = allowAutoCap && !capTxt && nTxt.length >= 10 && nTxt.length <= 240 && nxt.querySelectorAll('a').length === 0 && !/[?!]$/.test(nTxt) && (!/\.\s+[A-ZÄÖÜ]/.test(nTxt));
          if ((matchesTitleCap || isCaptionClass || hasCreditPipe || isSrfLegend || isShortStandaloneCaption) && nTxt.length < 350) {
            if (!capTxt) capTxt = nTxt.replace(/^legende\s*:\s*/i, '').trim();
            nxt.remove();
            break;
          }
        }
      }

      capTxt = capTxt.replace(/^(zoom|bild vergrößern|vollbild)\s*/i, '').trim();

      var bestUrl = findAnyImgUrl(box);
      if ((!bestUrl || isBadImgUrl(bestUrl)) && capTxt.length >= 10 && ldFallbackIdx < ldImages.length) {
        bestUrl = ldImages[ldFallbackIdx++];
      }
      if (!bestUrl || isBadImgUrl(bestUrl)) return;
      var isWikiThumb = /wikimedia\.org\/.*\/thumb\//i.test(bestUrl);
      if (!isWikiThumb && (/\/(?:videos?|audio|podcast|player|flowplayer|jwplayer|brightcove|preview)\//i.test(bestUrl) || /\/(?:thumb|thumbs|thumbnail)\/(?:1\d\d|2\d\d)\//i.test(bestUrl) || /\/teaser\/(?:1\d\d|2\d\d|3\d\d)\//i.test(bestUrl))) {
        box.remove();
        return;
      }

      var origImg = box.tagName === 'IMG' ? box : (box.querySelector ? box.querySelector('img[alt]:not([alt=""])') : null);
      var altTxt = origImg ? (origImg.getAttribute('alt') || '').trim() : '';

      var idx = savedFigs.length;
      savedFigs.push({ url: bestUrl, cap: capTxt, alt: altTxt });

      var pHolder = docClone.createElement('p');
      pHolder.setAttribute('data-foss-fig', String(idx));
      pHolder.textContent = 'FOSS_FIG_TOKEN_' + idx;

      var targetToReplace = box;
      while (targetToReplace.parentElement && !targetToReplace.parentElement.matches('article, main, [role="main"], body') && targetToReplace.parentElement.querySelectorAll('p, h2, h3, h4').length === 0 && targetToReplace.parentElement.textContent.replace(/\s+/g, ' ').trim().length <= capTxt.length + 20) {
        targetToReplace = targetToReplace.parentElement;
      }
      targetToReplace.replaceWith(pHolder);
    });

    // Zitat-/Bild-Listen (z. B. WDR-Zitatkarten in <ul><li>) vor Readability auflösen,
    // damit folgende Zwischenüberschriften (<h2>) nicht verloren gehen!
    docClone.querySelectorAll('ul, ol').forEach(function(list) {
      if (list.closest('nav, header, footer, aside, [data-keep-toc="1"]')) return;
      if (list.querySelector('blockquote, [data-foss-fig]')) {
        list.querySelectorAll(':scope > li').forEach(function(li) {
          while (li.firstChild) list.parentNode.insertBefore(li.firstChild, list);
        });
        list.remove();
      }
    });

    // Multi-Container-CMS (z.B. WDR/ARD, BBC, etc.) für Readability vereinheitlichen:
    // Wenn <article> mehrere Geschwister-Container mit Fließtext enthält, verhindere,
    // dass Readability nach dem ersten Container abschneidet.
    var mainArticleEl = docClone.querySelector('article') || docClone.querySelector('[role="main"], main');
    if (mainArticleEl) {
      // Alle verbliebenen leeren/reinen Layout-Wrapper innerhalb von <article> flachziehen,
      // die keine eigenen Klassen für Zitate/Boxen/Tabellen tragen, aber <p> oder <h2> enthalten
      var wrapperDivs = mainArticleEl.querySelectorAll('div, section');
      for (var wi = wrapperDivs.length - 1; wi >= 0; wi--) {
        var w = wrapperDivs[wi];
        if (!w.parentNode || w === mainArticleEl) continue;
        if (w.matches('blockquote, figure, table, ul, ol, [data-keep-toc], [data-keep-fig]')) continue;
        // Wenn das div/section direkten Fließtext (<p>) oder Zwischenüberschriften (<h2>-<h4>) enthält,
        // hebe seinen Inhalt direkt in den Eltern-Container, damit alle <p> Geschwister werden!
        if (w.querySelector('p, h2, h3, h4')) {
          while (w.firstChild) {
            w.parentNode.insertBefore(w.firstChild, w);
          }
          w.remove();
        }
      }
    }

    var artScope = docClone.querySelector('article, main, [role="main"]') || docClone.body;

    // 1. Allgemeine & internationale Inline-Teaser-Container vorab entfernen
    var inlineTeaserSelectors = [
      'aside:not(.infobox):not(.portable-infobox)',
      '[role="complementary"]',
      '[class*="teaser"]',
      '[class*="related"]',
      '[class*="recommend"]',
      '[class*="read-more"]',
      '[class*="readmore"]',
      '[class*="further"]',
      '[class*="more-on"]',
      '[class*="inline-link"]',
      '[class*="article-embed"]',
      '[class*="story-card"]',
      '[class*="promo"]',
      '[data-testid*="teaser"]',
      '[data-testid*="related"]',
      '[data-component*="teaser"]',
      '[data-component*="related"]'
    ].join(', ');

    artScope.querySelectorAll(inlineTeaserSelectors).forEach(function(el) {
      // Sicherheitsnetz: Nicht den gesamten Artikel oder Hauptcontainer löschen
      if (el === artScope || el.contains(artScope)) return;
      // Inline-Elemente mitten im Fließtext (z. B. <a class="teaser"> im Absatz) niemals löschen!
      var parentP = el.closest('p, li, blockquote, td, th');
      if (parentP && parentP.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      if (el.querySelectorAll('p').length <= 3) {
        el.remove();
      }
    });

    // 2. Übrig gebliebene Einzel-Link-Absätze entfernen (z. B. "... mehr", "... Read more")
    var readMoreSuffixRegex = /(\b(mehr|weiterlesen|zum artikel|zum beitrag|read more|continue reading|more on this|lire la suite|leer más|leggi tutto)\s*[»›→]?\s*)$/i;

    var rxFeedbackLink = /(?:\b(?:feedback|fanpost|leserpost|reaktionen|leserbriefe|kommentare|zuschriften|bezug|zu\s+dem\s+artikel|zum\s+artikel|reactions|fan\s*mail|comments|regarding|about\s+the\s+article|r[ée]actions|reacciones|reazioni)\s*(?:zu|auf|zum|zur|über|to|on|about|sur|a|su)\b|[:"]\s*$)/i;

    artScope.querySelectorAll('p, div').forEach(function(block) {
      if (block.closest('[data-foss-protected="1"]')) return;
      if (block.children.length === 1 && block.firstElementChild.tagName === 'A') {
        var txt = block.textContent.replace(/\s+/g, ' ').trim();
        var linkTxt = block.firstElementChild.textContent.replace(/\s+/g, ' ').trim();
        if (rxFeedbackLink.test(txt)) return;
        // Wenn der gesamte Block nur aus einem Link besteht und auf "mehr" / "read more" endet (oder kurz ist)
        if (txt === linkTxt && (readMoreSuffixRegex.test(txt) || (txt.length > 25 && txt.length < 220 && !/[.!?]$/.test(txt)))) {
          block.remove();
        }
      }
    });

    // Echte Artikel-Zwischenüberschriften (h2/h3) vor Readability sichern, falls Readability sie nach Medien/Zitaten verwirft
    var savedSubheads = [];
    var allScopePs = artScope.querySelectorAll('p');
    artScope.querySelectorAll('h2, h3').forEach(function(h) {
      if (h.closest('nav, header, footer, aside, [class*="teaser"], [class*="related"], [class*="more"], [class*="share"], [class*="comment"]')) return;
      var hTxt = h.textContent.replace(/\s+/g, ' ').trim();
      if (hTxt.length < 10 || hTxt.length > 140 || endSectionRegex.test(hTxt)) return;
      for (var pi = 0; pi < allScopePs.length; pi++) {
        var pCand = allScopePs[pi];
        if ((h.compareDocumentPosition(pCand) & Node.DOCUMENT_POSITION_FOLLOWING) && pCand.textContent.replace(/\s+/g, ' ').trim().length >= 80) {
          savedSubheads.push({ tag: h.tagName.toLowerCase(), text: hTxt, snippet: pCand.textContent.replace(/\s+/g, ' ').trim().slice(0, 60) });
          break;
        }
      }
    });

    var origWikiRoots = document.querySelectorAll('#mw-content-text .mw-parser-output, .mw-parser-output');
    var origWikiRoot = null;
    origWikiRoots.forEach(function(wr) {
      if (!origWikiRoot || wr.textContent.length > origWikiRoot.textContent.length) origWikiRoot = wr;
    });
    var article = null;
    if (origWikiRoot && origWikiRoot.textContent.trim().length > 400) {
      var wikiRoot = origWikiRoot.cloneNode(true);
      wikiRoot.querySelectorAll('.navbox, .vertical-navbox, .sistersitebox, .metadata, .ambox, .hatnote, .mw-editsection, .reflist, .references, .printfooter, #toc, .toc, #mw-panel-toc, .vector-toc, .mw-empty-elt, sup.reference, .noprint, .mw-authority-control, .spoken-wikipedia, .geo, [style*="display:none"], [style*="display: none"], style, script, svg').forEach(function(el) {
        el.remove();
      });
      wikiRoot.querySelectorAll('.mw-heading').forEach(function(hw) {
        var h = hw.querySelector('h1, h2, h3, h4');
        if (h) hw.replaceWith(h);
      });
      wikiRoot.querySelectorAll('ul.gallery').forEach(function(gal) {
        var frag = document.createDocumentFragment();
        gal.querySelectorAll('li.gallerybox').forEach(function(box) {
          var im = box.querySelector('img');
          if (!im) return;
          var rawS = im.getAttribute('src') || im.getAttribute('data-src') || '';
          if (rawS.startsWith('//')) rawS = window.location.protocol + rawS;
          var s = toAbsUrl(rawS).replace(/\/(?:120|220|240|330)px-([^/?#]+)/i, '/500px-$1');
          if (!s || isBadImgUrl(s)) return;
          var fig = document.createElement('figure');
          var newIm = document.createElement('img');
          newIm.setAttribute('src', s);
          fig.appendChild(newIm);
          var capEl = box.querySelector('.gallerytext');
          var capTxt = capEl ? capEl.textContent.replace(/\s+/g, ' ').trim() : '';
          if (capTxt) {
            var fc = document.createElement('figcaption');
            fc.textContent = capTxt;
            fig.appendChild(fc);
          }
          frag.appendChild(fig);
        });
        if (frag.childNodes.length > 0) gal.replaceWith(frag);
      });
      wikiRoot.querySelectorAll('table figure').forEach(function(tFig) {
        var divWrap = document.createElement('div');
        divWrap.innerHTML = tFig.innerHTML.replace(/<figcaption\b[^>]*>/gi, '<p style="font-size:0.85em; opacity:0.8; margin-top:0.3em;">').replace(/<\/figcaption>/gi, '</p>');
        tFig.replaceWith(divWrap);
      });
      wikiRoot.querySelectorAll('img').forEach(function(im) {
        var ss = im.getAttribute('srcset') || im.getAttribute('data-srcset') || '';
        var firstSs = ss ? ss.split(',')[0].trim().split(/\s+/)[0] : '';
        var raw = im.getAttribute('src') || im.getAttribute('data-src') || firstSs || '';
        if (raw.startsWith('//')) raw = window.location.protocol + raw;
        var s = toAbsUrl(raw);
        if (!s || /\.(svg|gif)(\?|#|$)/i.test(s) || /red_pog|blue_pog|green_pog|disambig|flag_of_/i.test(s) || isBadImgUrl(s)) im.remove();
        else { im.setAttribute('src', s); im.removeAttribute('srcset'); }
      });
      wikiRoot.querySelectorAll('h2, h3').forEach(function(h) {
        if (/^(inhaltsverzeichnis|contents|table of contents|sommaire|índice|indice|inhoud|spis treści|innehåll|содержание|目次|目录|einzelnachweise|fußnoten|references|notes|footnotes|références|referencias|note|bronnen|przypisy|примечания|参考文献)$/i.test(h.textContent.trim())) {
          h.remove();
        }
      });
      var h1El = document.querySelector('#firstHeading, h1');
      article = {
        title: (h1El ? h1El.textContent.trim() : document.title || ''),
        content: wikiRoot.innerHTML,
        textContent: wikiRoot.textContent,
        byline: ''
      };
    } else {
      article = new Readability(docClone, { charThreshold: 40, nbTopCandidates: 10 }).parse();
    }


    var netArticleLen = article && article.textContent ? article.textContent.replace(/\s+/g, ' ').trim().length - (subTeaserVal ? subTeaserVal.length : 0) : 0;
    if (!article || !article.textContent || netArticleLen < 200) {
      var ldTitle = '', ldBody = '', ldDesc = '';
      document.querySelectorAll('script[type="application/ld+json"]').forEach(function(sc) {
        try {
          var parsed = JSON.parse(sc.textContent);
          var stack = Array.isArray(parsed) ? parsed.slice() : [parsed];
          while (stack.length) {
            var item = stack.shift();
            if (!item || typeof item !== 'object') continue;
            if (item['@graph'] && Array.isArray(item['@graph'])) stack = stack.concat(item['@graph']);
            if (item.articleBody && typeof item.articleBody === 'string' && item.articleBody.trim().length > ldBody.length) {
              ldBody = item.articleBody.trim();
              if (item.headline) ldTitle = String(item.headline).trim();
              if (item.description && !subTeaserVal) ldDesc = String(item.description).trim();
            }
          }
        } catch (e) {}
      });
      if (ldBody.length >= 200) {
        if (ldDesc && !subTeaserVal) subTeaserVal = ldDesc;
        var htmlParts = [];
        ldBody.split(/\n+/).forEach(function(line) {
          var t = line.trim();
          if (t) htmlParts.push('<p>' + t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') + '</p>');
        });
        var existingFigHtml = (article && article.content && article.content.indexOf('FOSS_FIG_TOKEN_') !== -1) ? article.content : '';
        article = { title: ldTitle || (article && article.title) || document.title || '', content: existingFigHtml + htmlParts.join(''), textContent: ldBody, byline: (article && article.byline) || authorVal || '' };
      }
    }
    if (isGalleryUrl) {
      var galHtml = [], seenGal = {}, items = [];

      // Hilfsfunktion: findet die echte, funktionierende Bild-URL im JSON-Objekt (abgeglichen mit ldImages)
      function findUrlInJson(o) {
        var raw = JSON.stringify(o || {});
        var matches = raw.match(/https?:\/\/[^"'\s\\]+\.(?:jpg|jpeg|png|webp|avif)(?:\?[^"'\s\\]*)?/gi) || [];
        var best = '';
        for (var i = 0; i < matches.length; i++) {
          var u = toAbsUrl(matches[i]);
          if (isBadImgUrl(u) || /miniSquare|w=79\b|w=160\b|w=320\b|w=488\b|w=576\b|w=656\b/i.test(u)) continue;
          // Wenn diese URL (oder derselbe Bild-Key) schon verifiziert in ldImages liegt, nimm exakt die ldImages-URL!
          var k = normalizeImgKey(u);
          for (var j = 0; j < ldImages.length; j++) {
            if (normalizeImgKey(ldImages[j]) === k) return ldImages[j];
          }
          if (!best || /16x9|1920|1280|960|original/i.test(u)) best = u;
        }
        return best;
      }

      // Hilfsfunktion: findet den Beschreibungstext direkt auf derselben Ebene wie das Bild
      function findTextInJson(o) {
        if (!o || typeof o !== 'object') return '';
        var txtKeys = ['text', 'caption', 'description', 'copytext', 'subline', 'alt', 'content', 'summary'];
        for (var i = 0; i < txtKeys.length; i++) {
          var v = o[txtKeys[i]];
          if (typeof v === 'string') {
            var clean = v.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
            if (clean.length >= 25 && clean.length <= 800 && !/^https?:\/\//i.test(clean)) return clean;
          }
        }
        return '';
      }

      // Alle Arrays im gesamten Seiten-JSON durchsuchen
      function walkArrays(node) {
        if (!node || typeof node !== 'object') return;
        if (Array.isArray(node)) {
          if (node.length >= 2 && items.length < 2) {
            var candItems = [], localSeen = {}, withTextCount = 0;
            node.forEach(function(entry) {
              if (!entry || typeof entry !== 'object') return;
              var u = findUrlInJson(entry);
              var t = findTextInJson(entry) || (entry.image && findTextInJson(entry.image)) || (entry.media && findTextInJson(entry.media));
              if (u) {
                var k = normalizeImgKey(u);
                if (!localSeen[k]) {
                  localSeen[k] = true;
                  candItems.push({ url: u, cap: t || '' });
                  if (t) withTextCount++;
                }
              }
            });
            if (candItems.length >= 2 && withTextCount >= 1) { items = candItems; return; }
          }
          node.forEach(walkArrays);
          return;
        }
        Object.keys(node).forEach(function(k) { walkArrays(node[k]); });
      }

      document.querySelectorAll('*').forEach(function(el) {
        if (items.length >= 2) return;
        if (el.tagName === 'SCRIPT') {
          var st = (el.textContent || '').trim();
          var sIdx = st.indexOf('{'), eIdx = st.lastIndexOf('}');
          if (sIdx !== -1 && eIdx > sIdx && st.indexOf('http') !== -1) {
            try { walkArrays(JSON.parse(st.slice(sIdx, eIdx + 1))); } catch (e) {}
          }
        } else if (el.attributes) {
          for (var i = 0; i < el.attributes.length; i++) {
            var v = (el.attributes[i].value || '').trim();
            if (v.length > 100 && v.indexOf('http') !== -1 && (v[0] === '{' || v[0] === '[')) {
              try { walkArrays(JSON.parse(v)); } catch (e) {}
            }
          }
        }
      });

      // Fallback auf ldImages, falls wirklich kein JSON-Array existierte (auch für 1-Bild-Comics wie xkcd)
      if (items.length === 0 && ldImages.length >= 1) {
        ldImages.forEach(function(u) {
          var k = normalizeImgKey(u);
          if (!seenGal[k]) { seenGal[k] = true; items.push({ url: u, cap: '' }); }
        });
      }

      items.forEach(function(it) {
        var escCap = (it.cap || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
        galHtml.push('<figure><img src="' + it.url + '">' + (escCap ? '<figcaption>' + escCap + '</figcaption>' : '') + '</figure>');
      });

      if (galHtml.length === 1 && bigContentImgs.length === 1) {
        var comicTitle = (bigContentImgs[0].getAttribute('title') || bigContentImgs[0].getAttribute('alt') || '').trim();
        if (comicTitle.length >= 5 && galHtml[0].indexOf('<figcaption>') === -1) {
          galHtml[0] = galHtml[0].replace('</figure>', '<figcaption>' + comicTitle.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') + '</figcaption></figure>');
        }
      }

      if (galHtml.length >= 1) {
        heroImgUrl = '';
        heroCaption = '';
        var introHtml = '';
        if (!subTeaserVal) {
          var introCandidates = document.querySelectorAll('article p, main p, [role="main"] p');
          for (var ip = 0; ip < introCandidates.length; ip++) {
            var pEl = introCandidates[ip];
            if (pEl.closest('nav, header, footer, aside, figure, [class*="related"], [class*="teaser"], [class*="gallery"]')) continue;
            var introTxt = pEl.textContent.replace(/\s+/g, ' ').trim();
            if (introTxt.length >= 50 && introTxt.length <= 700 && !/^(stand|bildrechte|quelle)\s*:/i.test(introTxt)) {
              introHtml = '<p>' + introTxt.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') + '</p>';
              break;
            }
          }
        }
        article = {
          title: (document.querySelector('h1') && document.querySelector('h1').textContent.trim()) || document.title || '',
          content: introHtml + galHtml.join(''),
          textContent: galHtml.join(' '),
          byline: authorVal || ''
        };
      }
    }

    // Allgemeiner DOM-Absatz-Fallback, falls Readability nur den Bild-Header erwischt hat (z.B. Spiegel, News-SSR)
    var checkNetLen = article && article.textContent ? article.textContent.replace(/\s+/g, ' ').trim().length - (subTeaserVal ? subTeaserVal.length : 0) : 0;
    if (checkNetLen < 200) {
      var fallbackPs = [];
      (docClone.querySelector('article, main, [role="main"]') || docClone.body).querySelectorAll('p').forEach(function(p) {
        if (p.closest('nav, header, footer, aside, figure, [class*="teaser"], [class*="related"], [class*="comment"]')) return;
        var pt = p.textContent.replace(/\s+/g, ' ').trim();
        if (pt.length >= 60 && /[.!?]/.test(pt) && pt.toLowerCase() !== (subTeaserVal || '').toLowerCase()) {
          fallbackPs.push('<p>' + p.innerHTML + '</p>');
        }
      });
      if (fallbackPs.length >= 2) {
        var baseHtml = (article && article.content) ? article.content : '';
        article = {
          title: (article && article.title) || document.title || '',
          content: baseHtml + fallbackPs.join(''),
          textContent: fallbackPs.join(' '),
          byline: (article && article.byline) || authorVal || ''
        };
      }
    }

    if (!article) return 'TRY_OVERVIEW';

    var cleanDiv = document.createElement('div');
    cleanDiv.innerHTML = (article.content || '')
      .replace(/[\uE000-\uF8FF]/g, '')
      .replace(/\s*FOSS_KEEP_LINK_GUARD_TEXT_DENSITY_PROTECTION_FOR_READABILITY_PARSER_DO_NOT_REMOVE/g, '');

    // Globaler Schutz in cleanDiv: Keine Inline-Elemente (Datum, Zeit, Links, Spans) mitten aus einem Satz löschen!
    cleanDiv.querySelectorAll('p time, p [datetime], p span, p a, li time, li [datetime], li span, li a, blockquote time, td time').forEach(function(inlineEl) {
      var block = inlineEl.closest('p, li, blockquote, td, th');
      if (!block) return;
      var blockLen = block.textContent.replace(/\s+/g, ' ').trim().length;
      var elLen = inlineEl.textContent.replace(/\s+/g, ' ').trim().length;
      if (elLen > 0 && blockLen > elLen + 6) {
        inlineEl.remove = function() {};
      }
    });
    savedSubheads.forEach(function(sh) {
      if (cleanDiv.textContent.replace(/\s+/g, ' ').indexOf(sh.text) !== -1) return;
      cleanDiv.querySelectorAll('p').forEach(function(p) {
        if (p.textContent.replace(/\s+/g, ' ').trim().indexOf(sh.snippet) === 0) {
          var hEl = document.createElement(sh.tag);
          hEl.textContent = sh.text;
          p.parentNode.insertBefore(hEl, p);
        }
      });
    });

    cleanDiv.querySelectorAll('p[data-foss-fig]').forEach(function(p) {
      var idx = parseInt(p.getAttribute('data-foss-fig'), 10);
      var item = savedFigs[idx];
      if (!item || !item.url) { p.remove(); return; }
      var fig = document.createElement('figure');
      var im = document.createElement('img');
      im.setAttribute('src', item.url);
      if (item.alt) im.setAttribute('alt', item.alt);
      fig.appendChild(im);
      if (item.cap && item.cap.length >= 4) {
        var fc = document.createElement('figcaption');
        fc.textContent = item.cap;
        fig.appendChild(fc);
      }
      p.replaceWith(fig);
    });


    cleanDiv.querySelectorAll('p[data-keep-fig="1"]').forEach(function(pWrap) {
      var img = pWrap.querySelector('img');
      if (!img) return;
      var fig = document.createElement('figure');
      fig.setAttribute('data-keep-fig', '1');
      fig.appendChild(img);
      var capSpan = pWrap.querySelector('span[data-keep-cap="1"]');
      if (capSpan && capSpan.textContent.trim().length > 0) {
        var fc = document.createElement('figcaption');
        fc.textContent = capSpan.textContent
          .replace(/\s+/g, ' ')
          .replace(/(?:^|\s+)(?:zoom(?:\s+in)?|bild\s+vergrößern|vergrößern|vollbild|enlarge|zoomer|agrandir|ampliar|ingrandisci)\s*$/i, '')
          .trim();
        fig.appendChild(fc);
      }
      pWrap.replaceWith(fig);
    });

    var seenImgs = {}, usedKeys = {};
    cleanDiv.querySelectorAll('img').forEach(function(img) {
      var s = img.getAttribute('src') || '';
      if (!s || s.startsWith('data:')) { img.remove(); return; }
      var fileSlug = s.split('?')[0].split('#')[0].split('/').pop().replace(/\.[^.]+$/, '').toLowerCase();
      var key = (fileSlug && fileSlug.length >= 6 && !/^(image|img|photo|picture|bild|default|index)$/.test(fileSlug)) ? fileSlug : normalizeImgKey(s);
      usedKeys[key] = true;
      usedKeys[normalizeImgKey(s)] = true;
      var curFig = img.closest('figure');
      var curNext = img.parentElement ? img.parentElement.nextElementSibling : null;
      var curHasCap = !!(curFig && curFig.querySelector('figcaption') && curFig.querySelector('figcaption').textContent.trim().length > 0);

      if (seenImgs[key]) {
        var prevImg = seenImgs[key];
        var prevFig = prevImg.closest('figure');
        var prevHasCap = !!(prevFig && prevFig.querySelector('figcaption') && prevFig.querySelector('figcaption').textContent.trim().length > 0);

        // Wenn das neue Bild eine Bildunterschrift hat (oder in einer <figure> liegt), das alte ohne entfernen!
        if ((curHasCap && !prevHasCap) || (curFig && !prevFig)) {
          var oldParent = prevImg.parentElement;
          prevImg.remove();
          if (prevFig && !prevFig.querySelector('img')) prevFig.remove();
          else if (oldParent && oldParent !== cleanDiv && oldParent.textContent.trim().length === 0) oldParent.remove();
        } else {
          var curParent = img.parentElement;
          img.remove();
          if (curFig && !curFig.querySelector('img')) curFig.remove();
          else if (curParent && curParent !== cleanDiv && curParent.textContent.trim().length === 0) curParent.remove();
          return;
        }
      }
      seenImgs[key] = img;
      img.className = img.getAttribute('data-inline') === '1' ? 'reader-inline-img' : 'reader-full-img';
    });

    var firstCleanFigCheck = cleanDiv.querySelector('figure');
    if (firstCleanFigCheck && firstCleanFigCheck.querySelector('img') && heroImgUrl) {
      usedKeys[normalizeImgKey(heroImgUrl)] = true;
    }

    var heroKey = heroImgUrl ? normalizeImgKey(heroImgUrl) : '';
    var backupPool = ldImages.filter(function(u) {
      var k = normalizeImgKey(u);
      return !usedKeys[k] && k !== heroKey;
    });

    cleanDiv.querySelectorAll('figure').forEach(function(fig) {
      var figImg = fig.querySelector('img'), figCap = fig.querySelector('figcaption');
      if (figImg && figCap) {
        figCap.textContent = figCap.textContent
          .replace(/\s+/g, ' ')
          .replace(/([a-zäöüßéèàâêîôûçñáíóú]{2,})\.([A-ZÄÖÜÉÈÀÂÊÎÔÛÇÑÁÍÓÚ])/g, '$1. $2')
          .replace(/(?:^|\s+|(?<=[a-zäöüß.)]))(?:zoom(?:\s+in)?|bild\s+vergrößern|vergrößern|vollbild|enlarge|zoomer|agrandir|ampliar|ingrandisci)\s*$/i, '')
          .trim();
        fig.insertBefore(figImg, figCap);
      }
      if (!fig.querySelector('img')) {
        if (fig.querySelector('blockquote')) return;
        fig.remove();
      }
    });

    if (subTeaserVal) {
      var subLow = subTeaserVal.toLowerCase();
      cleanDiv.querySelectorAll('h1, h2, h3, h4, p').forEach(function(el) { if (el.textContent.replace(/\s+/g, ' ').trim().toLowerCase() === subLow) el.remove(); });
    }

    // Standalone-Lesezeitangaben (z.B. "5 Leseminuten", "4 min read", "6 minutes de lecture") entfernen
    cleanDiv.querySelectorAll('p, div, span, small, dd, li').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('img, p, h1, h2, h3')) return;
      var rt = el.textContent.replace(/\s+/g, ' ').trim();
      if (rt.length > 0 && rt.length <= 45 && /^(?:ca\.?\s*|approx\.?\s*|environ\s*)?\d+\s*(?:(?:lese)?minuten?|minutes?|minutos?|minuti|min\.?)(?:\s+(?:lesezeit|lesedauer|read|reading|de\s+lecture|di\s+lettura|de\s+lectura))?$/i.test(rt)) {
        el.remove();
      }
    });

    if (kickerText) {
      var kickLow = kickerText.toLowerCase();
      cleanDiv.querySelectorAll('h1, h2, h3, h4, p, div, span').forEach(function(el) {
        if (!el.querySelector('img, p, h1, h2') && el.textContent.replace(/\s+/g, ' ').trim().toLowerCase() === kickLow) {
          el.remove();
        }
      });
    }

    var firstCleanFig = cleanDiv.querySelector('figure');
    if (firstCleanFig && firstCleanFig.querySelector('img') && !firstCleanFig.querySelector('figcaption') && heroCaption) {
      var fc = document.createElement('figcaption'); fc.textContent = heroCaption; firstCleanFig.appendChild(fc);
    }

    // Alleinstehende Zoom-/Vollbild-Labels (z. B. DWD, Wikimedia) direkt in oder nach Bildern entfernen
    cleanDiv.querySelectorAll('p, div, span, a, small, figcaption').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('img, p, h1, h2, h3')) return;
      var zt = el.textContent.replace(/\s+/g, ' ').trim();
      if (/^(?:zoom(?:\s+in)?|bild\s+vergrößern|vergrößern|vollbild|enlarge|zoomer|agrandir|ampliar|ingrandisci)$/i.test(zt)) {
        el.remove();
      }
    });

    // Doppelte Bildunterschriften / Credits direkt nach einer <figure> entfernen
    cleanDiv.querySelectorAll('figure').forEach(function(fig) {
      var cap = fig.querySelector('figcaption');
      if (!cap) return;
      var capNorm = cap.textContent.replace(/\s+/g, ' ').trim().toLowerCase();
      if (capNorm.length < 4) return;
      var nxt = fig.nextElementSibling;
      while (nxt && !nxt.querySelector('img') && nxt.textContent.replace(/\s+/g, '').length === 0) {
        nxt = nxt.nextElementSibling;
      }
      if (nxt && /^(P|DIV|SPAN|SMALL|CITE|FIGCAPTION)$/.test(nxt.tagName) && !nxt.querySelector('img, h1, h2, h3, blockquote')) {
        var nxtNorm = nxt.textContent.replace(/\s+/g, ' ').trim().toLowerCase();
        if (nxtNorm === capNorm || (nxtNorm.length >= 6 && capNorm.indexOf(nxtNorm) !== -1)) {
          nxt.remove();
        }
      }
    });

    var allTopImgs = cleanDiv.querySelectorAll('img');
    if (allTopImgs.length >= 2) {
      var im0 = allTopImgs[0];
      var im1 = allTopImgs[1];
      var box0 = im0.closest('figure') || im0;
      var box1 = im1.closest('figure') || im1;
      var cap0 = box0.tagName === 'FIGURE' ? ((box0.querySelector('figcaption') || {}).textContent || '').trim() : '';
      var cap1 = box1.tagName === 'FIGURE' ? ((box1.querySelector('figcaption') || {}).textContent || '').trim() : '';
      var s0 = im0.getAttribute('src') || '';
      var s1 = im1.getAttribute('src') || '';
      var slug0 = s0.split('?')[0].split('/').pop().replace(/\.[^.]+$/, '');
      var slug1 = s1.split('?')[0].split('/').pop().replace(/\.[^.]+$/, '');
      var isSame = (slug0 && slug1 && slug0 === slug1) || normalizeImgKey(s0) === normalizeImgKey(s1) || (cap0.length > 0 && cap1.length === 0 && box1.previousElementSibling === box0);
      if (isSame) {
        if (!cap0 && cap1) box0.remove();
        else box1.remove();
      }
    }

    cleanDiv.querySelectorAll('[class*="tts"], [class*="player"], [class*="audio"], [class*="read-more"], [class*="byline"], [class*="timestamp"], [role="button"], time, audio, video, button').forEach(function(el) {
      if (el.closest('blockquote')) return;
      var parentBlock = el.closest('p, li, td, th, div');
      if (parentBlock && parentBlock !== cleanDiv && !parentBlock.querySelector('p, h1, h2, h3') && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 8) return;
      var boldEl = el.querySelector('strong, b');
      if (boldEl && boldEl.textContent.trim().length > 35) return;
      if (el.textContent.trim().length < 120 && !el.querySelector('img')) el.remove();
    });

    cleanDiv.querySelectorAll('a[href^="#"], time, [datetime]').forEach(function(el) {
      if (el.closest('[data-keep-toc="1"]')) return;
      var parentBlock = el.closest('p, li, blockquote, td, th, figcaption, div');
      var isInlineInSentence = parentBlock && parentBlock !== cleanDiv && !parentBlock.querySelector('p, h1, h2, h3') && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 8;
      if (el.tagName === 'A') {
        if (el.closest('h1, h2, h3, h4') || isInlineInSentence) {
          el.replaceWith(document.createTextNode(el.textContent));
          return;
        }
      } else if (isInlineInSentence) {
        return;
      }
      if (el.textContent.trim().length < 60 && !el.querySelector('img')) el.remove();
    });
    cleanDiv.querySelectorAll('details').forEach(function(d) {
      if (d.hasAttribute('data-keep-toc')) return;
      if (d.querySelectorAll('a').length >= 3) d.remove();
    });

    cleanDiv.querySelectorAll('a, p, span, div, li, small, dt, dd, label').forEach(function(el) {
      if (!el.parentNode || el.matches('article, main, body') || el.querySelector('img, h1, h2, h3, article') || el.closest('[data-keep-toc="1"]')) return;
      if (el.tagName === 'A') {
        var pBlock = el.closest('p, li, blockquote, td, th, figcaption');
        if (pBlock && pBlock.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 15) return;
      }
      var t = el.textContent.replace(/[^a-zA-ZäöüÄÖÜßéèàâêîôûçñáíóú\s-]/g, ' ').replace(/\s+/g, ' ').trim();
      if (t.length > 0 && t.length < 70) {
        if (/^(tts[-\s]?player(\s+überspringen)?|artikel\s+weiterlesen|weiter\s+zum\s+hauptinhalt|skip\s+(tts|audio|player|to\s+(main\s+)?content).*|continue\s+reading.*|read\s+article|passer\s+le\s+lecteur.*|lire\s+la\s+suite|saltar\s+al\s+contenido.*|seguir\s+leyendo)$/i.test(t)) {
          var parent = el.parentElement;
          el.remove();
          if (parent && parent !== cleanDiv && parent.textContent.trim().length === 0) parent.remove();
          return;
        }
        if (el.tagName !== 'A' &&
            /^(datum|date|fecha|data|data\s+publikacji|date\s+de\s+publication|erstellt|aktualisiert|stand|veröffentlicht|erstmals\s+publiziert(?:\s+am)?|geändert|von|lesedauer|lesezeit|kategorie|kategorien|rubrik|diskussion|kommentare|created|updated|published|posted|last\s+updated|modified|by|reading\s+time|read\s+time|category|categories|topic|discussion|comments|publié(?:\s+le)?|mis\s+[àa]\s+jour|temps\s+de\s+lecture|catégorie|discussion|commentaires|publicado(?:\s+el)?|actualizado|tiempo\s+de\s+lectura|categoría|discusión|comentarios|pubblicato|aggiornato|tempo\s+di\s+lettura|categoria|discussione|commenti)\s*:?$/i.test(t) ||
            (el.tagName !== 'A' &&
             /^(erstellt|aktualisiert|stand|veröffentlicht|erstmals\s+publiziert(?:\s+am)?|von|lesedauer|lesezeit|created|updated|published|posted|last\s+updated|by|reading\s+time|read\s+time|publié|mis\s+[àa]\s+jour|temps\s+de\s+lecture|publicado|actualizado|tiempo\s+de\s+lectura)\s*:?\s+\S/i.test(t) &&
             !/[.!?]\s+[A-ZÄÖÜ]/.test(t))) {
          el.remove();
          return;
        }
        if ((el.tagName === 'A' || el.querySelector('a')) &&
            /\b(google(\s+news)?|apple\s+news|whatsapp|telegram|flipboard|msn|facebook|instagram|twitter)\b/i.test(t) &&
            /\b(folgen|folge\s+uns|abonnieren|follow(\s+us)?|subscribe|suivez[-\s]nous|s[íi]guenos|seguici)\b/i.test(t)) {
          el.remove();
        }
      }
    });

    cleanDiv.querySelectorAll('h2, h3, h4, p, div, li, figure').forEach(function(el) {
      if (!el.parentNode || el.querySelector('img') || el.closest('[data-keep-toc="1"], [data-keep-fig="1"]') || (el.matches('div') && el.querySelector('p, h2, h3'))) return;
      var fullTxt = el.textContent.replace(/\s+/g, ' ').trim();
      if (fullTxt.length > 0 && fullTxt.length <= 60 && /^[-–—•*\s]*(anzeige|werbung|sponsored(\s+content)?|advertisement|promoted|publicit[ée]|publicidad|annuncio|empfehlungen unserer partner|partnerangebote)[-–—•*:\s]*$/i.test(fullTxt)) {
        el.remove();
        return;
      }
      if (fullTxt.length < 18) return;
      var links = el.querySelectorAll('a[href]');
      if (links.length >= 1) {
        if (rxFeedbackLink.test(fullTxt)) return;
        var linkTxtLen = 0;
        links.forEach(function(a) { linkTxtLen += a.textContent.replace(/\s+/g, ' ').trim().length; });
        var isInlineCallout = /^(lese[-\s]?tipp|auch interessant|lesen sie auch|mehr zum thema|video[-\s]?tipp|read\s*(also|more|next)|related|watch\s*also|lire\s*aussi|leer\s*tambi[ée]n)\s*:/i.test(fullTxt) && fullTxt.length < 220;
        var isSentenceInBody = (el.tagName === 'P' || el.tagName === 'LI') && /[.!?]$/.test(fullTxt) && !isInlineCallout && fullTxt.length > 45;
        if (!isSentenceInBody && (linkTxtLen / fullTxt.length >= 0.75 || isInlineCallout)) {
          if (!/^zoom$/i.test(fullTxt)) {
            var prev = el.previousElementSibling;
            if (prev && (prev.tagName === 'FIGURE' || (prev.querySelector('img') && prev.textContent.trim().length < 250))) {
              prev.remove();
            }
          }
          el.remove();
        }
      }
    });

    var rawEndCut = (shared && shared.rx && shared.rx.endCut) || /^(mehr zum thema|weitere\s+(themen|berichte\w*|artikel|beitr[äa]ge|meldungen|nachrichten|videos|audios|infos|informationen)|passend zum artikel|themen|schlagwörter|keywords|mots[-\s]?cl[ée]s|etiquetas|kommentare|leserkommentare|lesermeinungen|leserdebatte|\d+\s*(?:kommentare|empfehlungen?|likes?|antworten)|meistkommentiert|meistgelesen|auch interessant|lesen sie auch|mehr aus dem web|empfehlungen|produkttests|angebote|services|feedback|haben sie (?:eine meinung|fehler entdeckt)|fehler melden|inhaltlichen fehler melden|gemeinsam für freie presse|dieses\s+thema\s+im\s+programm|related(\s+(articles|stories|topics|posts|coverage))?|more\s+(on\s+this|stories|articles|reports|news|videos|about)|topics|tags|(reader\s+)?comments|reader\s+opinions|join\s+the\s+conversation|leave a (comment|reply)|\d+\s*(?:comments|recommendations?|likes?|replies)|most\s*(read|commented|popular)|read\s*(also|more|next)|recommended|from the web|deals|offers|buying guides|have you spotted an error|send us your feedback|sur le même sujet|autres\s+(articles|sujets|reportages)|commentaires|\d+\s*(?:commentaires|recommandations?)|lire aussi|bons plans|signaler une erreur|temas relacionados|m[áa]s\s+(noticias|art[íi]culos|reportajes)|comentarios|\d+\s*(?:comentarios|recomendaciones?)|leer también|ofertas|reportar un error)(?:$|\s*:|\s+[-–—?])/i;
    var rxExtraEndCut = /^(produktvergleiche(?:\s*,\s*angebote\s+und\s+services)?|angebote(?:\s+und\s+services)?|gutscheine|partnerangebote|shopping\s*(?:&|und)\s*service|passend zum artikel|lesermeinungen|leserdebatte|kommentare?|leserkommentare?|\d+\s*(?:kommentare?|empfehlungen?|likes?|antworten)|(?:(?:die|der|das|the|les|los|las|i|le|de|het)\s+)?(?:unsere\s+|aktuelle\s+|beliebte(?:sten)?\s+|meistgesehene(?:n)?\s+|mehr\s+|weitere\s+|our\s+|latest\s+|(?:most\s+)?popular\s+|most\s+watched\s+|trending\s+|featured\s+|more\s+|nos\s+|les\s+plus\s+populaires\s+|derni[èe]res?\s+|nuestros?\s+|m[áa]s\s+populares\s+|[úu]ltim[ao]s?\s+|pi[ùu]\s+popolari\s+|i\s+nostri\s+|ultim[ie]\s+|populairste\s+|onze\s+)?(?:[\p{L}0-9.-]+\s+)?(?:top[-\s]?)?(?:videos?|vid[ée]os?|v[íi]deos?|video[-\s]?stories|clips?|reels?|podcasts?|news|actualit[ée]s?|noticias?|notizie|nieuws|ratgeber|guides?|tests(?:\s*(?:&|und|and)\s*(?:vergleiche|reviews))?|empfehlungen|recommendations?|recommandations?|recomendaciones?|deals(?:\s*(?:&|und|and)\s*(?:angebote|offers))?|themen|topics?|sujets?|temas?|argomenti|onderwerpen)(?:\s+(?:aus\s+der\s+redaktion|der\s+woche|from\s+the\s+editors|of\s+the\s+week|de\s+la\s+r[ée]daction|de\s+la\s+redacci[óo]n))?|(?:beliebte|popular|trending)\s+[\p{L}0-9.-]+[-\s]?(?:themen|topics|tags)|product\s+comparisons?|deals\s*(?:&|and)\s*offers|vouchers|coupons|shopping\s*(?:&|and)\s*services|reader\s+opinions|join\s+the\s+conversation|\d+\s*(?:comments?|recommendations?|likes?|replies)|comparatifs?|bons\s+plans|codes\s+promo|commentaires?|\d+\s*(?:commentaires?|recommandations?)|comparativas?|ofertas\s+y\s+servicios|cupones|comentarios?|\d+\s*(?:comentarios?|recomendaciones?)|schlagwörter|themen|tags|topics|keywords|mots[-\s]?cl[ée]s|etiquetas|coverage\s+details|bias\s+distribution|similar\s+news\s+topics|insights\s+by\s+\w+\s+ai|\d+\s+articles?|factuality|ownership)(?:$|\s*:|\s+[-–—?])/iu;
    var endCutRegex = { test: function(s) { return rawEndCut.test(s) || rxExtraEndCut.test(s); } };

    cleanDiv.querySelectorAll('h1, h2, h3, h4, h5, h6, p, div, span, strong, b, li').forEach(function(el) {
      if (!el.parentNode || el.closest('[data-keep-toc="1"]') || el === cleanDiv) return;
      if (el.querySelector('p, h1, h2, h3, h4, article, section, ul, ol, figure, img')) return;
      var parentP = el.closest('p, li, blockquote, td, th');
      if (parentP && parentP.textContent.replace(/\s+/g, ' ').trim().length > el.textContent.replace(/\s+/g, ' ').trim().length + 10) return;
      var rawTxt = (el.textContent || '').replace(/[\u00AD\u200B-\u200D\uFEFF]/g, '');
      var txt = rawTxt.replace(/^[^a-zA-ZäöüÄÖÜß0-9]+/, '').replace(/\s+/g, ' ').trim();
      if (txt.length >= 4 && txt.length <= 65 && endCutRegex.test(txt)) {
        var idxInFull = (cleanDiv.textContent || '').indexOf(el.textContent || '');
        if (idxInFull !== -1 && idxInFull < 220) return;
        // Niemals abschneiden, wenn danach noch lange Fließtext-Absätze folgen (z.B. Kapitel "Geschichte" / "History")
        var hasBodyAfter = false;
        var allCleanPs = cleanDiv.querySelectorAll('p');
        for (var pi = 0; pi < allCleanPs.length; pi++) {
          if ((el.compareDocumentPosition(allCleanPs[pi]) & Node.DOCUMENT_POSITION_FOLLOWING) &&
              !allCleanPs[pi].querySelector('a') &&
              allCleanPs[pi].textContent.replace(/\s+/g, ' ').trim().length >= 140) {
            hasBodyAfter = true;
            break;
          }
        }
        var isHardEndClean = /^H[2-4]$/.test(el.tagName) && /(?:videos?|vid[ée]os?|v[íi]deos?|podcasts?|meistgelesen|most\s+read|beliebte(?:sten)?|most\s+popular|mehr\s+zum\s+thema|related\s+articles)/i.test(txt);
        if (hasBodyAfter && !isHardEndClean) return;
        var cur = el.closest('header, h1, h2, h3, h4, h5, h6, p, li, figure') || el;
        if (/^\d+\s*(?:empfehlungen?|likes?|recommendations?|recommandations?|recomendaciones?)\b/i.test(txt)) {
          var prevAuthor = cur.previousElementSibling;
          while (prevAuthor && prevAuthor.textContent.replace(/\s+/g, '').length === 0) prevAuthor = prevAuthor.previousElementSibling;
          if (prevAuthor && /^(P|DIV|SPAN|H[3-6]|STRONG|B)$/.test(prevAuthor.tagName) && !prevAuthor.querySelector('img, p') && prevAuthor.textContent.replace(/\s+/g, ' ').trim().length <= 60) {
            cur = prevAuthor;
          }
        }
        while (cur && cur !== cleanDiv) {
          var parent = cur.parentElement;
          while (cur) {
            var next = cur.nextElementSibling;
            cur.remove();
            cur = next;
          }
          while (parent && parent !== cleanDiv && !parent.nextElementSibling) {
            var emptyParent = parent;
            parent = parent.parentElement;
            if (!emptyParent.querySelector('img') && emptyParent.textContent.trim().length === 0) {
              emptyParent.remove();
            }
          }
          cur = (parent && parent !== cleanDiv) ? parent.nextElementSibling : null;
        }
      }
    });

    // Einzelne kurze Rubrik-/Format-Labels (z.B. "Analyse", "Opinion"), Kategorie-Links & Player-Zeiten ("00:00", "/", "01:43") oben entfernen
    var rxFormatKicker = /^(analyse|analysis|kommentar|meinung|opinion|leitartikel|editorial|kolumne|column|gastbeitrag|guest\s+essay|interview|reportage|hintergrund|background|explainer|fact[-\s]?check|faktencheck|exklusiv|exclusive|chronique|tribune|entretien|análisis|opinión|entrevista|analisi|opinione|intervista)$/i;
    cleanDiv.querySelectorAll('p, div, span, dd, dt, li').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('img, h1, h2, h3, p')) return;
      var t = el.textContent.replace(/\s+/g, ' ').trim();
      if (!t) return;
      var idxTop = (cleanDiv.textContent || '').indexOf(el.textContent || '');
      if (idxTop !== -1 && idxTop < 250) {
        if (/^(?:\d{1,2}:)?\d{1,2}:\d{2}$/.test(t) || t === '/' || t === '|') {
          el.remove();
          return;
        }
        if (rxFormatKicker.test(t)) {
          el.remove();
          return;
        }
        var a = el.querySelector('a[href]');
        if (a && t.length <= 35 && a.textContent.replace(/\s+/g, ' ').trim() === t && !/[.!?]$/.test(t)) {
          el.remove();
        }
      }
    });

    // UI-Sprunglinks & leere Sektions-Labels (z.B. "Artikel", "Kommentieren", "Nach oben", "Back to top") entfernen
    cleanDiv.querySelectorAll('h2, h3, p, div, span, a').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('img, p, h1, h2, h3')) return;
      var t = el.textContent.replace(/\s+/g, ' ').trim();
      if (/^(artikel|article|teilen|share|partager|compartir|condividi|delen|drucken|print|imprimer|imprimir|stampa|link\s+kopieren|copy\s+link|kommentieren|comment|leave a comment|nach oben|zum anfang|back to top|top|haut de page|subir|torna su)$/i.test(t)) {
        var parent = el.parentElement;
        el.remove();
        if (parent && parent !== cleanDiv && parent.textContent.trim().length === 0) parent.remove();
      }
    });

    // Kompakte Rubriken-/Breadcrumb-Kacheln ganz oben entfernen (niemals Inhaltsverzeichnisse mit #-Ankern!)
    cleanDiv.querySelectorAll('ul, ol, div, nav, p').forEach(function(box) {
      if (origWikiRoot || !box.parentNode || box === cleanDiv || box.closest('[data-keep-toc="1"]')) return;
      if (box.querySelector('h1, h2, h3, h4, blockquote, img, figure')) return;
      var links = box.querySelectorAll('a[href]');
      var items = box.querySelectorAll('li');
      if (links.length < 1 || links.length > 6 || (links.length === 1 && items.length < 2)) return;
      for (var ai = 0; ai < links.length; ai++) {
        var rawHref = (links[ai].getAttribute('href') || '').trim();
        if (rawHref.charAt(0) === '#' || (rawHref.indexOf('#') !== -1 && rawHref.split('#')[0] === location.href.split('#')[0])) return;
        if (links[ai].textContent.replace(/\s+/g, ' ').trim().length > 40) return;
      }
      var boxTxt = box.textContent.replace(/\s+/g, ' ').trim();
      if (box.hasAttribute('data-keep-toc') || box.closest('[data-keep-toc="1"]') || boxTxt.length > 120 || (items.length > 6)) return;
      var idxTop = (cleanDiv.textContent || '').indexOf(box.textContent || '');
      if (idxTop !== -1 && idxTop < 250) box.remove();
    });

    // Lose Fundraising-/Spenden-Überschriften & direkt zugehörige Spenden-Absätze nach Readability entfernen
    cleanDiv.querySelectorAll('h2, h3, h4').forEach(function(h) {
      if (!h.parentNode) return;
      var ht = h.textContent.replace(/\s+/g, ' ').trim();
      if (/^(spende\s+statt\s+paywall|uns\s+fehlen\s+noch\s+[\d.,]+\s*(?:euro|€|\$|£)|.*wir\s+brauchen\s+(?:deine|ihre)\s+(?:hilfe|unterstützung)\s*!?|support\s+(?:our|independent)\s+journalism|we\s+need\s+your\s+(?:help|support)\s*!?|chip\s+in|soutenez\s+notre\s+journalisme|apoya\s+nuestro\s+periodismo|sostieni\s+il\s+nostro\s+giornalismo)$/i.test(ht)) {
        var cur = h.nextElementSibling;
        var steps = 0;
        while (cur && steps < 5 && cur.tagName === 'P') {
          var pt = cur.textContent.replace(/\s+/g, ' ').trim();
          if (pt.length < 320 && /\b(euro|€|\$|£|spende\w*|unterstütz\w*|alarm\s+schlagen|freiheit\s+unter\s+druck|gesetzentwürfe|überwachung|donat\w*|support\w*|contribut\w*|journalism)\b/i.test(pt)) {
            var rm = cur;
            cur = cur.nextElementSibling;
            rm.remove();
            steps++;
          } else {
            break;
          }
        }
        h.remove();
      }
    });

    // Anti-Adblocker- und Consent-Blocker-Hinweise (inkl. direkt davorstehender Begrüßungs-Überschrift) entfernen
    cleanDiv.querySelectorAll('p, div, section, aside').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('p, div, h1, h2')) return;
      var t = el.textContent.replace(/\s+/g, ' ').trim();
      if (t.length > 0 && t.length < 500 && (rxAdblockOrConsentWall.test(t) || rxBotCheck.test(t))) {
        var prev = el.previousElementSibling;
        if (prev && /^H[2-4]$/.test(prev.tagName) && prev.textContent.trim().length < 80) {
          prev.remove();
        }
        el.remove();
      }
    });

    // Google-Preferred-Sources-Hinweise (als Link, Absatz oder Box) allgemein & international entfernen
    cleanDiv.querySelectorAll('a, p, div, section, aside, span, li').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('p, h1, h2, h3, article')) return;
      var t = el.textContent.replace(/\s+/g, ' ').trim();
      if (t.length > 0 && t.length < 240 && (
        (/\bgoogle\b/i.test(t) && /\b(bevorzug\w*|prefer\w*\s+(?:source|on|in)|source\s+pr[ée]f[ée]r[ée]e|fuente\s+preferida|fonte\s+preferita|voorkeursbron|nach\s+vorn\s+holen)\b/i.test(t)) ||
        /^google\s+news\s*:/i.test(t)
      )) {
        var cur = el.nextElementSibling;
        while (cur && cur.textContent.replace(/\s+/g, ' ').trim().length < 80 && /\b(aktivieren|mehr\s+erfahren|activate|learn\s+more|activer|en\s+savoir\s+plus|activar|attiva)\b/i.test(cur.textContent)) {
          var rm = cur; cur = cur.nextElementSibling; rm.remove();
        }
        var parent = el.parentElement;
        el.remove();
        if (parent && parent !== cleanDiv && !parent.querySelector('img') && parent.textContent.trim().length === 0) {
          parent.remove();
        }
      }
    });

    // Nachzügler-Linksammlungen und reine Link-Absätze am Artikelende entfernen – niemals Fließtext-Container!
    cleanDiv.querySelectorAll('ul, ol, div, section, p').forEach(function(box) {
      if (origWikiRoot || !box.parentNode || box === cleanDiv || box.closest('[data-keep-toc="1"], blockquote, figure, [data-foss-protected="1"]')) return;
      if (box.querySelector('h1, blockquote, img')) return;
      var links = box.querySelectorAll('a[href]');
      if (links.length < 1) return;
      var totalLen = box.textContent.replace(/\s+/g, ' ').trim().length;
      var linkLen = 0;
      links.forEach(function(a) { linkLen += a.textContent.replace(/\s+/g, ' ').trim().length; });

      // Bei einzelnen Links (< 2): Nur entfernen, wenn der gesamte Block fast ausschließlich aus diesem einen Link besteht (reiner Link-Absatz)
      if (links.length === 1 && (totalLen > 120 || linkLen / totalLen < 0.85)) return;

      // Echten Fließtext (Absätze mit >= 140 Zeichen, auch wenn Inline-Links darin sind!) niemals löschen
      if (box.tagName === 'P' && /[.!?]\s/.test(box.textContent)) return;
      var articleParagraphs = 0;
      box.querySelectorAll('p').forEach(function(p) {
        var pTxt = p.textContent.replace(/\s+/g, ' ').trim();
        if (pTxt.length >= 100 && /[.!?]/.test(pTxt)) articleParagraphs++;
      });
      if (articleParagraphs === 0 && totalLen > 0 && totalLen < 1500 && linkLen / totalLen >= 0.65) {
        box.remove();
      }
    });

    // <figure>-Zitate ohne Bild (z.B. SWR) in ein einheitliches, linksbündiges <blockquote> inkl. Autor umwandeln

    // Verbliebene Social-/Video-Embed-Karten (Plattform + Datum, z.B. "YouTube, 22.12.2026" / "Instagram, 23.12.2026") entfernen
    cleanDiv.querySelectorAll('p, div, figcaption, cite, small, blockquote').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv) return;
      var t = el.textContent.replace(/\s+/g, ' ').trim();
      if (t.length > 0 && t.length < 260 && (
        /^(?:social[-\s]?media[-\s]?beitrag|instagram[-\s]?beitrag|youtube[-\s]?video|tweet|post)\s+(?:auf|von|on|from|sur|en|su)\s+(?:instagram|youtube|x|twitter|tiktok|facebook|threads|bluesky|mastodon|vimeo)\b/i.test(t) ||
        /\b(?:youtube|instagram|tiktok|vimeo|dailymotion|spotify|soundcloud|twitter|x\.com|facebook|threads|bluesky|mastodon)\s*,\s*(?:\d{1,2}[./-]\d{1,2}[./-]20\d{2}|20\d{2}-\d{1,2}-\d{1,2}|\d{1,2}\.?\s+[a-zäöüéèàâêîôûçñáíóú]+\.?\s+20\d{2}|[a-z]+\s+\d{1,2},?\s+20\d{2})/i.test(t)
      )) {
        hasEmbeds = true;
        var prev = el.previousElementSibling;
        if (prev && /^(P|DIV|H[3-5])$/.test(prev.tagName) && !prev.querySelector('img')) {
          var pt = prev.textContent.replace(/\s+/g, ' ').trim();
          if (pt.length > 0 && pt.length < 160 && !/[.!?]$/.test(pt)) {
            prev.remove();
          }
        }
        var wrap = el.closest('figure, blockquote');
        if (wrap && wrap !== cleanDiv && wrap.textContent.replace(/\s+/g, ' ').trim().length < 320) {
          wrap.remove();
        } else {
          el.remove();
        }
      }
    });


    cleanDiv.querySelectorAll('figure').forEach(function(fig) {
      if (fig.querySelector('img, picture, video, iframe')) return;
      var bq = fig.querySelector('blockquote');
      if (!bq) return;
      var figCap = fig.querySelector('figcaption');
      if (figCap && !bq.querySelector('cite, footer')) {
        var authorTxt = figCap.textContent.replace(/\s+/g, ' ').trim();
        if (authorTxt) {
          var citeEl = document.createElement('cite');
          citeEl.textContent = authorTxt;
          bq.appendChild(citeEl);
        }
      }
      bq.removeAttribute('style');
      fig.replaceWith(bq);
    });

    cleanDiv.querySelectorAll('blockquote, blockquote *').forEach(function(el) {
      if (el.style && el.style.textAlign === 'center') el.style.textAlign = '';
    });

    cleanDiv.querySelectorAll('blockquote').forEach(function(bq) {
      bq.querySelectorAll('p').forEach(function(p) {
        var idxSplit = p.textContent.indexOf('QUOTE_CITE_SPLIT::');
        if (idxSplit !== -1) {
          var qPart = p.textContent.slice(0, idxSplit).trim();
          var aPart = p.textContent.slice(idxSplit + 18).trim();
          p.textContent = qPart;
          if (aPart) {
            var cEl = document.createElement('cite');
            cEl.textContent = aPart;
            bq.appendChild(cEl);
          }
        }
      });
      function isLikelyQuoteAuthor(quoteBody, cand) {
        if (!cand || cand.length < 3 || cand.length > 120) return false;
        if (/[.!?;:]$/.test(cand) && !/\b20\d{2}$/.test(cand)) return false;
        if (/^[–—-]\s*\S+.*(?:\(@[a-zA-Z0-9_]+\)|\b20\d{2}\b)/.test(cand)) return true;
        var cleanCand = cand.replace(/^[–—-]\s*/, '').trim();
        var words = cleanCand.split(/\s+/);
        if (words.length > 9) return false;
        if (/^[a-zäöüß]/.test(cleanCand) && !/^(?:von|de|del|della|van|von\s+der|zu)\s+[A-ZÄÖÜ]/.test(cleanCand)) return false;

        var hasDash = /^[–—-]\s*\S/.test(cand);
        // Typische Satzwörter (Artikel/Hilfsverben/Konjunktionen) schließen aus, dass eine Zitatzeile als Autor missdeutet wird
        var hasSentenceWords = /\b(?:und|oder|aber|denn|weil|dass|das|der|die|den|dem|des|ein|eine|einer|eines|ist|sind|war|waren|wird|werden|hat|haben|hatte|ich|du|er|sie|es|wir|ihr|man|nicht|auch|noch|nur|schon|sehr|hier|dort|jetzt|immer|nie|alle|alles|and|or|but|because|that|the|a|an|is|are|was|were|will|would|has|have|had|i|you|he|she|it|we|they|not|also|very|here|there|now|always|never|all)\b/i.test(cleanCand);
        if (!hasDash && hasSentenceWords) return false;

        // Ohne Gedankenstrich muss es wie ein echter Name / Titel / Quelle aussehen (mind. 2 Großbuchstaben-Wörter, z. B. "Max Mustermann" oder "Max Mustermann, Sprecher")
        var isNamedSpeaker = /^[A-ZÄÖÜ][a-zäöüßA-ZÄÖÜ.-]+(?:\s+(?:von|de|del|van|der|zu|am|im|in|aus|[A-ZÄÖÜ][a-zäöüßA-ZÄÖÜ.-]+)){1,4}(?:\s*[,(–—-]\s*[^.!?]{2,50})?$/.test(cleanCand);
        if (!hasDash && !isNamedSpeaker) return false;
        return true;
      }

      var bqPs = bq.querySelectorAll('p');
      if (bqPs.length >= 2 && !bq.querySelector('cite, footer, small')) {
        var lastP = bqPs[bqPs.length - 1];
        var lpTxt = lastP.textContent.replace(/\s+/g, ' ').trim();
        var prevBodyTxt = bqPs[bqPs.length - 2].textContent.replace(/\s+/g, ' ').trim();
        if (isLikelyQuoteAuthor(prevBodyTxt, lpTxt)) {
          var cFromP = document.createElement('cite');
          cFromP.textContent = lpTxt.replace(/^[–—-]\s*/, '').trim();
          lastP.replaceWith(cFromP);
        }
      }
      if (!bq.querySelector('cite')) {
        var lastSpan = bq.querySelector('p > span:last-child, p > small:last-child, p > em:last-child, p > strong:last-child');
        if (lastSpan) {
          var spTxt = lastSpan.textContent.replace(/\s+/g, ' ').trim();
          var bodyWithoutSpan = bq.textContent.replace(/\s+/g, ' ').trim().slice(0, -spTxt.length).trim();
          if (bodyWithoutSpan.length > 15 && isLikelyQuoteAuthor(bodyWithoutSpan, spTxt)) {
            lastSpan.remove();
            var cFromSpan = document.createElement('cite');
            cFromSpan.textContent = spTxt.replace(/^[–—-]\s*/, '').trim();
            bq.appendChild(cFromSpan);
          }
        }
      }
      if (!bq.querySelector('cite')) {
        var fullBq = bq.textContent.replace(/\s+/g, ' ').trim();
        var mSocial = fullBq.match(/^(.{20,}?)\s+([–—-]\s*[A-ZÄÖÜ][^–—]{2,90}?(?:\(@[a-zA-Z0-9_]+\)|\b20\d{2}\b)[^–—]{0,30})$/);
        var mTail = mSocial ||
                    fullBq.match(/^(.{25,}?[.!?…„“"»«’'])\s+((?:[–—-]\s*)?[A-ZÄÖÜ][a-zäöüßA-ZÄÖÜ0-9.,\s()-]{2,70})$/) ||
                    fullBq.match(/^(.{25,}?)\s+((?:[–—-]\s*)?[A-ZÄÖÜ][a-zäöüß-]+(?:\s+(?:von|de|del|van|der|zu|[A-ZÄÖÜ][a-zäöüß-]+)){1,3}(?:\s*[,(–—-]\s*[^.!?]{2,60})?)$/);
        if (mTail && isLikelyQuoteAuthor(mTail[1], mTail[2])) {
          bq.innerHTML = '';
          var pClean = document.createElement('p');
          pClean.textContent = mTail[1].trim();
          bq.appendChild(pClean);
          var cFromTail = document.createElement('cite');
          cFromTail.textContent = mTail[2].replace(/^[–—-]\s*/, '').trim();
          bq.appendChild(cFromTail);
        }
      }
      var nxt = bq.nextElementSibling;
      while (nxt && !nxt.querySelector('img') && nxt.textContent.replace(/\s+/g, '').length === 0) {
        var emptyEl = nxt;
        nxt = nxt.nextElementSibling;
        emptyEl.remove();
      }
      if (nxt && /^(P|DIV|SPAN|SMALL|CITE|FIGCAPTION|FOOTER)$/.test(nxt.tagName) && !nxt.querySelector('img, blockquote, h1, h2, h3')) {
        var nTxt = nxt.textContent.replace(/\s+/g, ' ').trim();
        var fullBqTxt = bq.textContent.replace(/\s+/g, ' ').trim();
        if (isLikelyQuoteAuthor(fullBqTxt, nTxt)) {
          var cleanAuthor = nTxt.replace(/^[–—-]\s*/, '').trim();
          var citeEl = document.createElement('cite');
          citeEl.textContent = cleanAuthor;
          bq.appendChild(citeEl);
          nxt.remove();
        }
      }
      var innerCite = bq.querySelector('cite, footer, small');
      if (innerCite) {
        if (innerCite.tagName !== 'CITE') {
          var newCite = document.createElement('cite');
          newCite.textContent = innerCite.textContent.replace(/^[–—-]\s*/, '').trim();
          innerCite.replaceWith(newCite);
          innerCite = newCite;
        }
        innerCite.style.cssText = 'display:block !important; text-align:left !important; font-style:normal !important; font-size:0.82em !important; line-height:1.4 !important; margin-top:0.7em !important; color:var(--muted, inherit) !important; opacity:0.85 !important;';
      }
    });

    cleanDiv.querySelectorAll('[style]').forEach(function(el) {
      if (el.tagName !== 'CITE') el.removeAttribute('style');
    });

    var rxLeadingDatePrefix = /^(?:(?:datum|date|fecha|data|data\s+publikacji|date\s+de\s+publication|stand|veröffentlicht|erstellt|aktualisiert|published|posted|created|updated|publié(?:\s+le)?|publicado(?:\s+el)?|pubblicato|gepubliceerd|opublikowano|publicerad)\s*:?\s*)?(?:(?:\d{1,2}[./-]\d{1,2}[./-]20\d{2}|20\d{2}-\d{1,2}-\d{1,2}|\d{1,2}\.?\s+(?:januar|februar|märz|april|mai|juni|juli|august|september|oktober|november|dezember|january|february|march|may|june|july|october|december|janvier|février|mars|avril|juin|juillet|août|septembre|octobre|novembre|décembre|enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|octubre|noviembre|diciembre|jan|feb|mär|mar|apr|jun|jul|aug|sep|sept|okt|oct|nov|dez|dec)\.?\.?\s+20\d{2}|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+\d{1,2},?\s+20\d{2})(?:\s*[,|•–-]?\s*(?:um|at|à|alle)?\s*\d{1,2}[:.]\d{2}(?:\s*(?:uhr|cet|cest|mez|mesz|utc|gmt|am|pm))?)?\s*)+/i;

    function isPureDateLine(txt) {
      if (!txt || txt.length > 65 || !/20\d{2}/.test(txt)) return false;
      return txt.replace(rxLeadingDatePrefix, '').replace(/[\s.,:/|•–-]+/g, '').length === 0;
    }

    if (pubDateRaw) {
      cleanDiv.querySelectorAll('p, div, span').forEach(function(block) {
        if (block.querySelector('img, pre, code, h1, h2, h3')) return;
        var firstChild = block.firstElementChild;
        if (firstChild && /^(SPAN|TIME|SMALL|EM|I|STRONG|B|DIV|P)$/.test(firstChild.tagName)) {
          if (isPureDateLine(firstChild.textContent.replace(/\s+/g, ' ').trim())) {
            firstChild.remove();
            while (block.firstChild && (block.firstChild.nodeName === 'BR' || (block.firstChild.nodeType === 3 && !block.firstChild.nodeValue.trim()))) {
              block.firstChild.remove();
            }
          }
        }
        if (block.firstChild && block.firstChild.nodeType === 3) {
          var newVal = block.firstChild.nodeValue.replace(/^\s+/, '').replace(rxLeadingDatePrefix, '');
          if (newVal !== block.firstChild.nodeValue.replace(/^\s+/, '')) {
            block.firstChild.nodeValue = newVal;
            while (block.firstChild && (block.firstChild.nodeName === 'BR' || (block.firstChild.nodeType === 3 && !block.firstChild.nodeValue.trim()))) {
              block.firstChild.remove();
            }
          }
        }
      });
    }

    for (var pass = 0; pass < 3; pass++) {
      cleanDiv.querySelectorAll('ul, ol, li, p, div, section, figure').forEach(function(el) {
        if (el.querySelector('img, svg, iframe, pre, code')) return;
        var cleanTxt = el.textContent.replace(/\s+/g, ' ').trim();
        var parentBlock = el.parentElement ? el.parentElement.closest('p, li, blockquote, td, th, div') : null;
        var isPartOfSentence = parentBlock && parentBlock !== cleanDiv && !parentBlock.querySelector('p, h1, h2, h3') && parentBlock.textContent.replace(/\s+/g, ' ').trim().length > cleanTxt.length + 6;
        if (cleanTxt.replace(/[\s•·|-]/g, '').length === 0 || /^https?:\/\/\S+$/i.test(cleanTxt) || (!isPartOfSentence && pubDateRaw && isPureDateLine(cleanTxt))) {
          el.remove();
        }
      });
    }

    cleanDiv.querySelectorAll('ul, ol').forEach(function(list) {
      var links = list.querySelectorAll('a[href]');
      var share = 0;
      links.forEach(function(a) { if (/facebook|whatsapp|twitter|x\.com|linkedin|telegram|reddit|pinterest|mailto:/i.test(a.href + a.textContent)) share++; });
      if (share >= 2 && links.length <= 8) list.remove();
    });

    var firstEl = cleanDiv.firstElementChild;
    if (firstEl && firstEl.tagName === 'IMG') {
      var wrapFig = document.createElement('figure');
      firstEl.parentNode.insertBefore(wrapFig, firstEl);
      wrapFig.appendChild(firstEl);
      if (heroCaption) { var fc0 = document.createElement('figcaption'); fc0.textContent = heroCaption; wrapFig.appendChild(fc0); }
    } else if (firstEl && firstEl.tagName === 'FIGURE' && !firstEl.querySelector('figcaption') && heroCaption) {
      var fc1 = document.createElement('figcaption'); fc1.textContent = heroCaption; firstEl.appendChild(fc1);
    }

    var cleanedTrailing = true;
    while (cleanedTrailing) {
      cleanedTrailing = false;
      cleanDiv.querySelectorAll('h1, h2, h3, h4, h5, h6, p, div, span, strong, b').forEach(function(h) {
        if (!h.parentNode || h === cleanDiv || h.querySelector('p, div, h1, h2, h3, h4, img, ul, ol, blockquote')) return;
        var isHeading = /^H[1-6]$/.test(h.tagName);
        var hTxt = h.textContent.replace(/^[^a-zA-ZäöüÄÖÜß0-9]+/, '').replace(/\s+/g, ' ').trim();
        if (!isHeading && !(hTxt.length >= 4 && hTxt.length <= 65 && endCutRegex.test(hTxt))) return;
        var target = (!isHeading && h.closest('p') && h.closest('p').textContent.replace(/\s+/g, ' ').trim() === h.textContent.replace(/\s+/g, ' ').trim()) ? h.closest('p') : h;
        var next = target.nextElementSibling;
        while (next && !next.querySelector('img') && next.textContent.replace(/\s+/g, '').length === 0) {
          var empty = next;
          next = next.nextElementSibling;
          empty.remove();
        }
        if (!next) {
          var parent = target.parentElement;
          target.remove();
          cleanedTrailing = true;
          while (parent && parent !== cleanDiv && !parent.querySelector('img') && parent.textContent.replace(/\s+/g, '').length === 0) {
            var up = parent.parentElement;
            parent.remove();
            parent = up;
          }
        }
      });
    }

    if (heroImgUrl && !cleanDiv.querySelector('img')) {
      var fallbackList = isGovCms && ldImages.length > 0 ? ldImages : [heroImgUrl];
      fallbackList.slice().reverse().forEach(function(fUrl) {
        if (!fUrl) return;
        var heroFig = document.createElement('figure');
        var heroIm = document.createElement('img');
        heroIm.className = 'reader-full-img';
        heroIm.setAttribute('src', fUrl);
        heroFig.appendChild(heroIm);
        if (fUrl === heroImgUrl && heroCaption) {
          var heroCapEl = document.createElement('figcaption');
          heroCapEl.textContent = heroCaption;
          heroFig.appendChild(heroCapEl);
        }
        cleanDiv.insertBefore(heroFig, cleanDiv.firstChild);
      });
    }

    if (cleanDiv.firstElementChild && cleanDiv.firstElementChild.querySelector('img')) {
      var topEl = cleanDiv.firstElementChild;
      var topImg = topEl.querySelector('img');
      var topKey = topImg ? normalizeImgKey(topImg.getAttribute('src') || '') : '';
      var topCapTxt = ((topEl.querySelector('figcaption') || {}).textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
      var topAltTxt = (topImg ? (topImg.getAttribute('alt') || '') : '').replace(/\s+/g, ' ').trim().toLowerCase();

      cleanDiv.querySelectorAll('figure, div, p, img').forEach(function(node) {
        if (node === topEl || node.contains(topEl) || topEl.contains(node)) return;
        if (node.tagName !== 'IMG' && node.querySelectorAll('p').length > 1) return;

        var boxImg = node.tagName === 'IMG' ? node : node.querySelector('img');
        var boxSrc = boxImg ? (boxImg.getAttribute('src') || '') : '';
        var boxKey = boxSrc ? normalizeImgKey(boxSrc) : '';
        var boxAlt = boxImg ? (boxImg.getAttribute('alt') || '').replace(/\s+/g, ' ').trim().toLowerCase() : '';
        var boxCap = node.tagName === 'IMG' ? '' : ((node.querySelector('figcaption') || {}).textContent || node.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();

        var isBrokenUrl = !boxSrc || /^data:image\/svg/i.test(boxSrc) || /ix\.deimgs|[?&]width=(?:[1-9]|[1-9]\d)(?:&|$)/i.test(boxSrc);
        var hasBrokenWrap = node.tagName !== 'IMG' && !!node.querySelector('.img-broken-wrap');
        var sameImgKey = topKey && boxKey && topKey === boxKey;
        var sameCaption = topCapTxt.length >= 15 && boxCap.length >= 15 && (boxCap.indexOf(topCapTxt.slice(0, 30)) !== -1 || topCapTxt.indexOf(boxCap.slice(0, 30)) !== -1);
        var sameAlt = boxCap.length === 0 && ((topAltTxt.length >= 25 && boxAlt === topAltTxt) || (topCapTxt.length >= 25 && boxAlt === topCapTxt));
        var orphanAltMatchesCap = boxAlt.length >= 25 && topCapTxt.length >= 15 && boxCap.length === 0;

        if (sameImgKey || sameCaption || sameAlt || hasBrokenWrap || (boxImg && (isBrokenUrl || orphanAltMatchesCap))) {
          // Wenn das untere Duplikat eine echte (längere/andere) Bildunterschrift hat und das obere nur den alt-Text, übernehme die echte!
          if (boxCap.length >= 15 && (!topCapTxt || topCapTxt === topAltTxt || boxCap.length > topCapTxt.length + 10)) {
            var realCapEl = node.querySelector('figcaption');
            var realCapText = realCapEl ? realCapEl.textContent.replace(/\s+/g, ' ').trim() : '';
            if (realCapText) {
              var topCapEl = topEl.querySelector('figcaption');
              if (!topCapEl) {
                topCapEl = document.createElement('figcaption');
                topEl.appendChild(topCapEl);
              }
              topCapEl.textContent = realCapText;
              topCapTxt = realCapText.toLowerCase();
            }
          }
          var parentFig = node.closest('figure');
          node.remove();
          if (parentFig && !parentFig.querySelector('img') && parentFig.textContent.trim().length === 0) {
            parentFig.remove();
          }
        }
      });
    }

    cleanDiv.querySelectorAll('p, div, span, a, button, li, strong, small').forEach(function(el) {
      if (!el.parentNode || el === cleanDiv || el.querySelector('img, h1, h2, h3, h4, article, section')) return;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 0 && txt.length < 80 && /tts[-\s]?player|artikel\s+weiterlesen|weiter\s+zum\s+hauptinhalt|skip\s+tts|skip\s+audio|skip\s+to\s+content|continue\s+reading/i.test(txt)) {
        el.remove();
      }
    });

    // Eingebettete Audio- und Video-Vorschaubilder im Artikeltext entfernen (niemals ganze Textabschnitte löschen!)
    cleanDiv.querySelectorAll('figure, div, p').forEach(function(el) {
      if (el === cleanDiv.firstElementChild) return;
      if (el.querySelectorAll('p').length > 1 || el.textContent.replace(/\s+/g, ' ').trim().length > 260) return;
      var im = el.querySelector('img');
      if (!im) return;
      var src = im.getAttribute('src') || '';
      var cls = (el.className || '') + ' ' + (im.className || '');
      var parentA = im.closest('a[href]');
      var href = parentA ? (parentA.getAttribute('href') || '') : '';
      if (/audio-player|video-player|media-player|brightcove|jwplayer|youtube|vimeo|ardmediathek|zdfmediathek|ardsounds/i.test(cls + ' ' + href + ' ' + src)) {
        el.remove();
      }
    });



    // Internationale Video-Karussell-Sektionen & Video-Karten am Artikelende sauber abschneiden
    var firstVidCardStart = null;
    cleanDiv.querySelectorAll('p, div, span').forEach(function(el) {
      if (firstVidCardStart || el === cleanDiv || el.querySelector('img, p, h1, h2, h3')) return;
      var t = el.textContent.replace(/\s+/g, ' ').trim();
      if (/^(?:[a-z0-9äöüß-]+\s+)?(?:video|vidéo|vídeo|wideo)$/i.test(t) && t.length <= 25 && !/^(?:zum\s+video|watch\s+video|play\s+video|voir\s+la\s+vidéo|ver\s+vídeo)$/i.test(t)) {
        var card = el.parentElement;
        while (card && card !== cleanDiv && card.parentElement !== cleanDiv) {
          if (card.querySelector('img') && card.querySelector('h2, h3, h4') && card.querySelectorAll('p').length <= 3) {
            firstVidCardStart = card;
            break;
          }
          card = card.parentElement;
        }
        if (!firstVidCardStart) {
          var prev = el.previousElementSibling;
          if (prev && /^H[2-4]$/.test(prev.tagName)) prev = prev.previousElementSibling;
          if (prev && (prev.tagName === 'FIGURE' || (prev.querySelector('img') && prev.textContent.trim().length < 150))) {
            firstVidCardStart = prev;
          }
        }
      }
    });
    if (firstVidCardStart) {
      var cur = firstVidCardStart;
      while (cur && cur !== cleanDiv) {
        var parent = cur.parentElement;
        while (cur) {
          var nxt = cur.nextElementSibling;
          cur.remove();
          cur = nxt;
        }
        cur = (parent && parent !== cleanDiv) ? parent.nextElementSibling : null;
      }
    }


    // Absätze, die mitten im Satz mit einem Komma beginnen (z.B. nach entfernten Infoboxen), wieder an den vorherigen Absatz anhängen
    cleanDiv.querySelectorAll('p').forEach(function(p) {
      if (!p.parentNode) return;
      var txt = p.textContent.replace(/^\s+/, '');
      if (/^,/.test(txt)) {
        var prev = p.previousElementSibling;
        while (prev && prev.tagName !== 'P' && prev.textContent.replace(/\s+/g, '').length === 0) {
          prev = prev.previousElementSibling;
        }
        if (prev && prev.tagName === 'P') {
          prev.textContent = prev.textContent.replace(/\s+$/, '') + txt;
          p.remove();
        }
      }
    });

        // Inhaltsbilder wieder direkt als verlinktes Bild (alte Methode) öffnen
        cleanDiv.querySelectorAll('img').forEach(function(img) {
          if (img.classList.contains('reader-inline-img')) return;
          var fullSrc = img.getAttribute('src') || '';
          if (!fullSrc || !fullSrc.startsWith('http') || !img.parentNode || img.closest('a.reader-img-link')) return;
          if (/pixel|track|beacon|analytics|vgwort|ioam|ivw|doubleclick|adsystem|1x1|spacer|blank/i.test(fullSrc)) {
            var emptyFig = img.closest('figure');
            img.remove();
            if (emptyFig && !emptyFig.querySelector('img')) emptyFig.remove();
            return;
          }

          if (!img.closest('a')) {
            var link = document.createElement('a');
            link.href = fullSrc;
            link.target = '_blank';
            link.rel = 'noopener';
            link.className = 'reader-img-link';
            img.parentNode.insertBefore(link, img);
            link.appendChild(img);
          }
        });

        // Kurze Eigenwerbe-/Sendungshinweis-Blöcke im Artikel entfernen (international)
        var rxPromoHead = /^(doku-?reihe|sendungshinweis|tv-?tipp|mediathek|streaming|podcast|newsletter|mehr zum thema|weiterführend|watch now|listen now|read more|related|recommended|à voir aussi|en savoir plus|ver también|leggi anche)/i;
        var rxPromoBody = /(streaming-?portal|in der mediathek|im tv|ab \d{1,2}[:.]\d{2}\s*uhr|sehen sie die|hören sie|jetzt anhören|jetzt ansehen|watch on|stream on|listen on|available on|subscribe to)/i;
        cleanDiv.querySelectorAll('h2, h3').forEach(function(h) {
          var hTxt = h.textContent.replace(/\s+/g, ' ').trim();
          if (/^(inhaltsverzeichnis|contents|table of contents|sommaire|table des matières|índice|indice|inhoud|spis treści|innehåll|tartalomjegyzék|содержание|目次|目录)$/i.test(hTxt)) {
            h.remove();
            return;
          }
          var next = h.nextElementSibling;
          var afterNext = next ? next.nextElementSibling : null;
          if (next && next.tagName === 'P' && (!afterNext || /^H[1-4]$/.test(afterNext.tagName))) {
            var pTxt = next.textContent.replace(/\s+/g, ' ').trim();
            if (pTxt.length < 260 && (rxPromoHead.test(hTxt) || rxPromoBody.test(pTxt))) {
              next.remove();
              h.remove();
            }
          }
        });

        var hasExistingToc = !!cleanDiv.querySelector('[data-keep-toc="1"]');
        var allHeads = cleanDiv.querySelectorAll('h2, h3');
        if (!hasExistingToc && allHeads.length >= 3 && (cleanDiv.textContent || '').trim().length >= 1400) {
          var fullLang = (pageLang || navigator.language || 'en').toLowerCase().replace('_', '-');
          var baseLang = fullLang.split('-')[0];
          var tocLabels = {
            en: 'Contents', ar: 'المحتويات', tlh: 'De’Hom', cs: 'Obsah',
            de: 'Inhaltsverzeichnis', el: 'Περιεχόμενα', eo: 'Enhavo', es: 'Índice',
            et: 'Sisukord', fa: 'فهرست مطالب', fr: 'Sommaire', he: 'תוכן עניינים',
            iw: 'תוכן עניינים', hu: 'Tartalomjegyzék', id: 'Daftar isi', in: 'Daftar isi',
            it: 'Indice', ja: '目次', nl: 'Inhoud', pl: 'Spis treści',
            pt: 'Índice', ro: 'Cuprins', ru: 'Содержание', sh: 'Sadržaj',
            hr: 'Sadržaj', sr: 'Садржај', sv: 'Innehåll', tr: 'İçindekiler',
            uk: 'Зміст', vi: 'Mục lục', zh: '目录',
            'zh-tw': '目錄', 'zh-hk': '目錄', 'zh-mo': '目錄', 'zh-hant': '目錄',
            da: 'Indhold', no: 'Innhold', nb: 'Innhold', nn: 'Innhald',
            fi: 'Sisällys', ko: '목차'
          };

          var tocDetails = document.createElement('details');
          tocDetails.setAttribute('data-foss-toc', '1');

          var tocSummary = document.createElement('summary');
          tocSummary.textContent = tocLabels[fullLang] || tocLabels[baseLang] || 'Contents';
          tocDetails.appendChild(tocSummary);

          var tocUl = document.createElement('ul');
          var rxSkipHeads = /^(einzelnachweise|literatur|weblinks|siehe auch|fußnoten|quellen|references|external links|see also|notes|footnotes|further reading|bibliography|sources|références|voir aussi|bibliographie|liens externes|referencias|véase también|enlaces externos|bibliografía|note|bibliografia|collegamenti esterni|voci correlate|bronnen|zie ook|externe links|przypisy|bibliografia|linki zewnętrzne|zobacz też)$/i;

          allHeads.forEach(function(h, idx) {
            var t = h.textContent.replace(/\s+/g, ' ').trim();
            if (!t || t.length > 100 || rxSkipHeads.test(t)) return;
            var id = h.id || ('foss-sec-' + idx);
            h.id = id;
            var li = document.createElement('li');
            var a = document.createElement('a');
            a.href = '#' + id;
            a.textContent = t;
            li.appendChild(a);
            tocUl.appendChild(li);
          });

          if (tocUl.children.length >= 3) {
            tocDetails.appendChild(tocUl);
            var firstHeadTarget = allHeads[0].closest('.mw-heading') || allHeads[0];
            firstHeadTarget.parentNode.insertBefore(tocDetails, firstHeadTarget);
          }
        }

        // Code-Blöcke (<pre>) für den eingebauten Copy-Button des Readers bereinigen
        cleanDiv.querySelectorAll('pre').forEach(function(pre) {
          pre.querySelectorAll('button, [role="button"], [class*="copy"], [class*="line-number"], [aria-hidden="true"]').forEach(function(noise) {
            if (noise.tagName !== 'CODE' && !noise.querySelector('code')) noise.remove();
          });
          if (!pre.querySelector('code')) {
            var codeWrap = document.createElement('code');
            codeWrap.innerHTML = pre.innerHTML;
            pre.innerHTML = '';
            pre.appendChild(codeWrap);
          }
        });

        cleanDiv.querySelectorAll('*').forEach(function(el) {
          if (!el.attributes) return;
          for (var i = el.attributes.length - 1; i >= 0; i--) {
            var attrName = el.attributes[i].name.toLowerCase();
            var attrVal = (el.attributes[i].value || '').trim().toLowerCase();
            if (attrName.indexOf('on') === 0 ||
                ((attrName === 'href' || attrName === 'src' || attrName === 'action') &&
                 (attrVal.indexOf('javascript:') === 0 || attrVal.indexOf('vbscript:') === 0 || (attrVal.indexOf('data:') === 0 && attrVal.indexOf('data:image/') !== 0)))) {
              el.removeAttribute(el.attributes[i].name);
            }
          }
        });

        cleanDiv.querySelectorAll('figcaption').forEach(function(fc) {
          fc.textContent = fc.textContent
            .replace(/\s+/g, ' ')
            .replace(/\s*\b(?:zoom(?:\s+in)?|bild\s+vergrößern|vergrößern|vollbild|enlarge|zoomer|agrandir|ampliar|ingrandisci)\s*$/i, '')
            .trim();
        });

        var cleanTitle = (dwdTitle || article.title || '').replace(/\bsrc_[a-z0-9_-]+(?:\[[^\]]*\])?\{([^}]*)\}/gi, '$1');

        var rawByline = (authorVal || article.byline || '').replace(/\s+/g, ' ').trim();
        // Verhindern, dass Datumsangaben, Uhrzeiten oder "Stand/Aktualisiert"-Texte als Autor (Personen-Icon) angezeigt werden
        if (
          /^\d{1,2}\.\d{1,2}\.\d{2,4}/.test(rawByline) ||
          /^\d{4}-\d{2}-\d{2}/.test(rawByline) ||
          /^(stand|aktualisiert|veröffentlicht|erstellt|published|updated|created|modified)\b/i.test(rawByline) ||
          (/\b\d{1,2}:\d{2}\b/.test(rawByline) && !/[a-zA-ZäöüÄÖÜß]{3,}/.test(rawByline.replace(/\b(uhr|cet|cest|mez|mesz|am|pm)\b/gi, '')))
        ) {
          rawByline = '';
        }

        return JSON.stringify({
          title: cleanTitle,
          content: cleanDiv.innerHTML,
          text: article.textContent || '',
          date: pubDateRaw,
          modifiedDate: modifiedDateRaw,
          siteName: siteName,
          subTeaser: subTeaserVal,
          byline: rawByline,
          lang: pageLang,
          hasEmbeds: hasEmbeds,
          hasPaywall: hasPaywall
        });
      } catch (e) { return 'null'; }
    })();
