window.__fossShared = {
  siteRules: {
    'chip.de': {
      keepOnly: 'article'
    },
    'der-postillon.com': {
      noAutoCaption: true,
      protect: [
        '[itemprop="articleBody"] a[href*="/202"]',
        '.post a[href*="/202"]',
        '.hentry a[href*="/202"]',
        'main a[href*="/202"]'
      ]
    },
    'taz.de': {
      remove: [
        '[class*="abonnement"]',
        '[class*="wochentaz"]',
        '[class*="campaign"]'
      ],
      removeText: [
        'Die taz ist eine unabhängige, linke und meinungsstarke Tageszeitung'
      ]
    }
  },

  getSiteRule: function(host) {
    var h = (host || window.location.hostname || '').toLowerCase();
    var rules = this.siteRules || {};
    var keys = Object.keys(rules);
    for (var i = 0; i < keys.length; i++) {
      var d = keys[i];
      if (h === d || h.endsWith('.' + d)) return rules[d];
    }
    return null;
  },

  rx: {
    badImg: /1x1|0x0|spacer|pixel|blank|transparent|clear\.gif|empty|placeholder|loader|spinner|logo|icon|favicon|avatar|author|profil|badge|emoji|smiley|button|btn|share|social|advert|adserver|doubleclick|googlesyndication|criteo|taboola|outbrain|sponsor|promo|banner|widget/i,
    adDims: /(?:^|[^\d])(?:728x90|970x250|970x90|468x60|300x250|336x280|300x600|160x600|120x600|320x50|320x100|300x50|250x250|200x200|700x150|1400x300|1800x300|360x300|360x200|220x316|180x150|180x100|800x480)(?:[^\d]|$)/i,
    tinyW: /[?&](?:w|width|h|height|size)=(?:[1-9]|[1-9]\d|1[0-4]\d)(?:&|$)/i,
    adLabels: /^[-–—•*\s]*(anzeige|werbung|verlagsangebot|partnerangebot|empfehlungen unserer partner|sponsored(\s+(content|post|link|by))?|advertisement|advertorial|promoted|paid\s+(content|post)|partner\s+content|publicit[ée]|contenu\s+sponsoris[ée]|publicidad|contenido\s+patrocinado|pubblicit[àa]|contenuto\s+sponsorizzato|annuncio|advertentie|gesponsord|publicidade|patrocinado|reklama|materiał\s+sponsorowany|annons|sponsrat\s+innehåll)[-–—•*:\s]*$/i,
    newsTitle: /\b(newsletter|postfach|briefing|morgenlage|abendblatt|inbox|digest|bulletin|bolet[íi]n|notiziario|nieuwsbrief|biuletyn)\b/i,
    newsAct: /\b(anmeld\w*|abonnier\w*|kostenlos\w*|abmeld\w*|eintrag\w*|subscribe\w*|sign\s*up|opt[-\s]?in|free|unsubscribe|inscri\w*|s'abonner|suscr[íi]b\w*|apúntate|iscriv\w*|aanmeld\w*|inschrijv\w*|zapisz\s+si[ęe]|subskryb\w*)\b/i,
    endCut: /^(mehr\s+(?:zum\s+thema|zu|über|aus)\b|weitere\s+(?:themen|artikel|beitr[äa]ge|berichte|meldungen|nachrichten)\b|(?:unsere\s+|aktuelle\s+|beliebte\s+|mehr\s+|weitere\s+|our\s+|latest\s+|popular\s+|trending\s+|featured\s+|more\s+|nos\s+|derni[èe]res?\s+|nuestros?\s+|[úu]ltim[ao]s?\s+|i\s+nostri\s+|ultim[ie]\s+|onze\s+)?(?:top[-\s]?)?(?:videos?|vid[ée]os?|v[íi]deos?|video[-\s]?stories|clips?|reels?|podcasts?|news|actualit[ée]s?|noticias?|notizie|nieuws|ratgeber|guides?|tests(?:\s*(?:&|und|and)\s*(?:vergleiche|reviews))?|empfehlungen|recommendations?|recommandations?|recomendaciones?|deals(?:\s*(?:&|und|and)\s*(?:angebote|offers))?|themen|topics?|sujets?|temas?|argomenti|onderwerpen)(?:\s+(?:aus\s+der\s+redaktion|from\s+the\s+editors|de\s+la\s+r[ée]daction|de\s+la\s+redacci[óo]n))?(?:$|\s*:)|(?:beliebte|popular|trending)\s+[\p{L}0-9.-]+[-\s]?(?:themen|topics|tags)(?:$|\s*:)|themen|schlagworte|unsere\s+quellen|quellen\s+zum\s+artikel|teilen\s+sie\s+ihre\s+meinung|(?:diesen\s+)?artikel\s+(?:mit\s+freunden\s+)?teilen|beitrag\s+teilen|abonnieren|jetzt\s+abonnieren|unterstützen|immer\s+auf\s+dem\s+laufenden\s+bleiben|folgen\s+sie\s+uns|kommentare|leserkommentare|\d+\s*kommentare|meistkommentiert|meistgelesen|auch\s+interessant|das\s+könnte\s+(?:sie|dich|euch)\s+auch\s+interessieren|lesen\s+sie\s+auch|mehr\s+aus\s+dem\s+web|empfehlungen|feedback|inhaltlichen\s+fehler\s+melden|gemeinsam\s+für\s+freie\s+presse|willkommen\s+hier\s+unten|dieses\s+thema\s+im\s+programm|im\s+programm\b|sendung\s+zum\s+thema|beitrag\s+(?:aus|in)\s+der\s+sendung|ausgestrahlt\s+(?:in|am)|downloads?|medien\s+zum\s+artikel|fotos\s+zum\s+artikel|kontakt\s+zum\s+artikel|pressekontakt|häufige\s+fragen|(?:der\s+|unser\s+|kostenloser\s+)?newsletter\b|related(\s+(articles|stories|topics|posts))?|more\s+(?:on|about|stories|from)\b|our\s+sources|share\s+(?:this\s+)?(?:article|story|post)|subscribe(?:\s+now)?|support\s+us|buy\s+us\s+a\s+coffee|before\s+you\s+go|enjoyed\s+this\s+(?:article|story|post)|you\s+might\s+also\s+like|stay\s+(?:updated|informed|connected)|follow\s+us|topics|tags|categories|(reader\s+)?comments|leave\s+a\s+(comment|reply)|\d+\s*comments|most\s*(read|commented|popular|viewed)|read\s*(also|more|next)|further\s+reading|recommended(\s+for\s+you)?|from\s+the\s+web|around\s+the\s+web|media\s+contact|press\s+contact|frequently\s+asked\s+questions|broadcast\s+(?:in|on)|aired\s+on|on\s+(?:tv|radio)\s+programme|sur\s+le\s+m[êe]me\s+sujet|plus\s+(?:sur|d'articles)\b|[àa]\s+lire\s+aussi|voir\s+aussi|articles\s+similaires|vous\s+aimerez\s+aussi|nos\s+sources|partager\s+(?:cet\s+)?article|s'abonner|nous\s+soutenir|suivez[-\s]nous|commentaires|laisser\s+un\s+commentaire|les\s+plus\s+lus|diffus[ée]\s+(?:dans|le|sur)|ce\s+sujet\s+dans\s+l'[ée]mission|temas\s+relacionados|m[áa]s\s+(?:sobre|noticias|art[íi]culos)\b|noticias\s+relacionadas|leer\s+tambi[ée]n|ver\s+tambi[ée]n|tambi[ée]n\s+te\s+puede\s+interesar|nuestras\s+fuentes|compartir\s+(?:este\s+)?art[íi]culo|suscr[íi]bete|ap[óo]yanos|s[íi]guenos|comentarios|lo\s+m[áa]s\s+le[íi]do|emitido\s+en|este\s+tema\s+en\s+el\s+programa|leggi\s+anche|articoli\s+correlati|altro\s+su|potrebbe\s+interessarti\s+anche|le\s+nostre\s+fonti|condividi\s+(?:questo\s+)?articolo|abbonati|seguici|commenti|pi[ùu]\s+letti|trasmesso\s+(?:in|su)|lees\s+ook|gerelateerde\s+artikelen|meer\s+over|dit\s+vind\s+je\s+misschien\s+ook\s+interessant|deel\s+dit\s+artikel|abonneren|volg\s+ons|reacties|meest\s+gelezen|leia\s+tamb[ée]m|artigos\s+relacionados|coment[áa]rios|mais\s+lidas|czytaj\s+tak[żz]e|powi[ąa]zane\s+artyku[łl]y|komentarze|najcz[ęe][śs]ciej\s+czytane|l[äa]s\s+ocks[åa]|relaterade\s+artiklar|kommentarer|mest\s+l[äa]sta)\b|\((?:partnerangebot|anzeige|werbung|sponsored)\)/iu,
    uiNoise: /^(tts[-\s]?player(\s+überspringen)?|artikel\s+(anhören|weiterlesen)|weiter\s+zum\s+hauptinhalt|vorlesen\s+lassen|skip\s+(tts|audio|player|to\s+(main\s+)?content).*|listen\s+to\s+(this\s+)?article|continue\s+reading.*|read\s+(full\s+)?article|passer\s+le\s+lecteur.*|[ée]couter\s+l'article|lire\s+la\s+suite|saltar\s+al\s+contenido.*|escuchar\s+(el\s+)?art[íi]culo|seguir\s+leyendo|ascolta\s+l'articolo|continua\s+a\s+leggere|luister\s+naar\s+dit\s+artikel|lees\s+verder)$/i,
    socialFollow: /\b(google(\s+news)?|apple\s+news|whatsapp|telegram|flipboard|msn|facebook|instagram|twitter|x\.com|linkedin|tiktok|youtube|mastodon|bluesky)\b/i,
    socialAction: /\b(folgen|folge\s+uns|abonnieren|bevorzugen|kanal\s+beitreten|follow(\s+us)?|prefer|subscribe|join\s+channel|suivez[-\s]nous|s'abonner|s[íi]guenos|suscr[íi]bete|seguici|iscriviti|volg\s+ons|abonneer|obserwuj|subskrybuj|f[öo]lj\s+oss)\b/i,
    playerCtrl: /^(?:audio|video)(?:beitrag|clip)?(?:\s+(?:starten|abspielen).*)?$|^(?:listen|watch|play)(?:\s+(?:to\s+(?:this\s+)?)?(?:article|audio|video|clip))?.*$|^(?:[ée]couter|regarder|lire)(?:\s+l'(?:article|audio|vid[ée]o))?.*$|^(?:escuchar|ver|reproducir)(?:\s+(?:el\s+)?(?:art[íi]culo|audio|v[íi]deo))?.*$|^(?:ascolta|guarda|riproduci).*$|^(?:luister|bekijk|afspelen).*$/i,
    playerLoad: /^(?:video|audio)\s*(?:lädt|wird geladen)\.{0,3}$|^loading\s*(?:video|audio)\.{0,3}$|^chargement\s*(?:de\s*la\s*)?(?:vid[ée]o|audio)\.{0,3}$|^cargando\s*(?:v[íi]deo|audio)\.{0,3}$|^caricamento\s*(?:video|audio)\.{0,3}$|^(?:video|audio)\s*laden\.{0,3}$/i
  },

  abs(u) {
    if (!u || u.startsWith('data:') || u.startsWith('blob:')) return '';
    u = u.replace(/&amp;/gi, '&').replace(/(\$\{formatId\}|%24%7BformatId%7D)/gi, '605').replace(/;jsessionid=[^?#]*/i, '');
    if (/il\.srf\.ch\/images\/.*[?&]imageUrl=/i.test(u)) {
      var srfMatch = u.match(/[?&]imageUrl=(https?[^&]+)/i);
      if (srfMatch) {
        try { u = decodeURIComponent(srfMatch[1]); } catch (e) {}
      }
    }
    if (/\.cloudimg\.io\//i.test(u)) {
      u = u.replace(/([?&])width=(?:[1-9]|[1-9]\d|[12]\d\d)(?=&|$)/i, '$1width=800');
      u = u.replace(/([?&])q=\d+(?=&|$)/i, '$1q=80');
    }
    if (/(\{[^}]+\}|%7B[^%]+%7D)/i.test(u)) return '';
    try { return new URL(u.trim(), window.location.href).href; } catch (e) { return ''; }
  },

  normalizeKey(url) {
    var proxyMatch = url.match(/[?&](?:imageUrl|url|src)=(https?[^&]+)/i);
    if (proxyMatch) {
      try { url = decodeURIComponent(proxyMatch[1]); } catch (e) {}
    }
    return url.split(';')[0].split('?')[0].split('#')[0]
      .replace(/,[a-f0-9]{6,12}$/i, '')
      .replace(/(\/picture\/\d+)\/\d+\//i, '$1/')
      .replace(/\/(?:16x9|16x7|4x3|1x1|3x2|sendungsbild|teaser|hero)(?:-[a-z0-9]+)?\//gi, '/')
      .replace(/(_v-[a-z0-9_-]+|_w\d+[_-]r[\d.]+.*|[-_]\d{2,4}x\d{2,4}|_\d{3,4}|[-_](?:16x9|16x7|4x3|1x1|3x2|xs|sm|md|lg|xl|thumb|teaser|hero|lead|full|large|small|big))(\.[a-z0-9]+)$/i, '$2')
      .toLowerCase();
  },

  isBadImg(u, strict) {
    if (!u || !u.startsWith('http') || this.rx.badImg.test(u) || this.rx.adDims.test(u)) return true;
    if (strict && (/\.(svg|gif)(\?|#|$)/i.test(u) || /\/14\/|\/160w\/|1x1-small/i.test(u) || /[?&]w=(79|80|64|48|32)(&|$)/i.test(u))) return true;
    return false;
  },

  fromSrcset(ss, strict) {
    if (!ss) return '';
    var best = '', maxW = -1, self = this;
    ss.replace(/&amp;/gi, '&').split(/,(?=\s*(?:https?:\/\/|\/|\.\.?\/))/i).forEach(function(item) {
      var p = item.trim().split(/\s+/), cand = self.abs(p[0]);
      if (self.isBadImg(cand, strict)) return;
      var w = p[1] && p[1].endsWith('w') ? (parseInt(p[1], 10) || 0) : (p[1] && p[1].endsWith('x') ? (parseFloat(p[1]) || 1) * 1000 : 0);
      if (w >= maxW) { maxW = w; best = cand; }
    });
    return best;
  },

  findImg(el, strict) {
    if (!el) return '';
    var nodes = [el];
    if (el.querySelectorAll) el.querySelectorAll('source, img, picture, noscript, template').forEach(function(n) { nodes.push(n); });
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (strict && n.closest && n.closest('[class*="author"], [class*="avatar"], [class*="icon"], [class*="logo"]')) continue;
      var loaded = this.abs((n.getAttribute && n.getAttribute('data-loaded-src')) || (n.complete && n.naturalWidth > 120 ? n.currentSrc : ''));
      if (!this.isBadImg(loaded, strict) && !this.rx.tinyW.test(loaded)) return loaded;
      var ss = this.fromSrcset((n.getAttribute && (n.getAttribute('data-srcset') || n.getAttribute('srcset'))) || '', strict);
      if (ss && !this.rx.tinyW.test(ss)) return ss;
    }
    for (var j = 0; j < nodes.length; j++) {
      var cur = nodes[j];
      if (cur.tagName === 'NOSCRIPT' || cur.tagName === 'TEMPLATE') {
        var tmp = document.createElement('div');
        if (cur.content) tmp.appendChild(cur.content.cloneNode(true)); else tmp.innerHTML = cur.textContent || cur.innerHTML || '';
        var subUrl = this.findImg(tmp, strict); if (subUrl) return subUrl;
      }
      if (cur.attributes) {
        for (var a = 0; a < cur.attributes.length; a++) {
          var attr = cur.attributes[a];
          if (!attr.value || attr.name === 'href' || attr.name === 'alt' || attr.name === 'title' || attr.name === 'aria-label') continue;
          var rawVal = attr.value.trim().replace(/(\$\{formatId\}|%24%7BformatId%7D)/gi, '605');
          var m = rawVal.match(/https?:\/\/[^"'\s\\]+\.(?:jpg|jpeg|png|webp|avif|gif)(?:[;?][^"'\s\\]*)?|https?:\/\/(?:blogger\.googleusercontent\.com|lh[3-6]\.googleusercontent\.com|[1-4]\.bp\.blogspot\.com|bp\.blogspot\.com)\/[^"'\s\\]+|^(?:\/|\.\.?\/)[^"'\s\\]+\.(?:jpg|jpeg|png|webp|avif|gif)(?:[;?][^"'\s\\]*)?/i);
          if (m) { var u = this.abs(m[0]); if (!this.isBadImg(u, strict)) return u; }
        }
      }
      var bg = ((cur.getAttribute && cur.getAttribute('style')) || '').match(/background-image\s*:\s*url\(['"]?([^'")]+)['"]?\)/i);
      if (bg) { var uBg = this.abs(bg[1]); if (!this.isBadImg(uBg, strict)) return uBg; }
      var src = this.abs(cur.currentSrc || (cur.getAttribute && cur.getAttribute('src')) || '');
      if (!this.isBadImg(src, strict)) return src;
    }
    return '';
  }
};
