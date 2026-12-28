package com.example.engine

/**
 * Modularized JavaScript payloads injected into the built-in WebView to capture
 * multi-quality video/audio streams across modern websites (YouTube, TikTok, Facebook,
 * Instagram, X/Twitter, Reddit, Vimeo, Dailymotion, HLS.js, DASH.js, Shaka, Video.js,
 * JW Player, Plyr, HTML5 <video>/<audio>, ld+json VideoObject, and PerformanceResourceTiming).
 */
object WebMediaSnifferJs {

    val BROWSER_MEDIA_SCAN_JS = """
        (function() {
          try {
            var results = [];
            var seen = {};
            var pageTitle = (document.title || '').replace(/\s+/g, ' ').trim();
            var pageDuration = -1;
            var mediaEls = document.querySelectorAll('video, audio');
            for (var mi = 0; mi < mediaEls.length; mi++) {
              var el = mediaEls[mi];
              if (isFinite(el.duration) && el.duration > 0) {
                var d = Math.round(el.duration);
                if (d > pageDuration) pageDuration = d;
              }
            }
            if (pageDuration <= 0) {
              var metaDur = document.querySelector('meta[property="video:duration"], meta[property="og:video:duration"], meta[itemprop="duration"]');
              if (metaDur && metaDur.content) {
                var rawMd = metaDur.content.trim();
                var md = parseInt(rawMd, 10);
                if (!isFinite(md) || md <= 0) {
                  var iso = rawMd.match(/PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?/i);
                  if (iso) {
                    md = (parseInt(iso[1] || '0', 10) * 3600) + (parseInt(iso[2] || '0', 10) * 60) + parseInt(iso[3] || '0', 10);
                  }
                }
                if (isFinite(md) && md > 0) pageDuration = md;
              }
            }

            function stripRangeParams(u) {
              try {
                if (u.indexOf('range=') === -1 && u.indexOf('bytestart=') === -1 && u.indexOf('byteend=') === -1) return u;
                var hashIdx = u.indexOf('#');
                var hash = hashIdx !== -1 ? u.substring(hashIdx) : '';
                var noHash = hashIdx !== -1 ? u.substring(0, hashIdx) : u;
                var qIdx = noHash.indexOf('?');
                if (qIdx === -1) return u;
                var base = noHash.substring(0, qIdx);
                var parts = noHash.substring(qIdx + 1).split('&').filter(function(p) {
                  var k = p.split('=')[0].toLowerCase();
                  return k !== 'range' && k !== 'rn' && k !== 'rbuf' && k !== 'bytestart' && k !== 'byteend';
                });
                return (parts.length ? (base + '?' + parts.join('&')) : base) + hash;
              } catch (e) { return u; }
            }

            function isJunkUrl(u) {
              var l = u.toLowerCase();
              if (l.indexOf('ump=1') !== -1 || l.indexOf('sabr=1') !== -1 || l.indexOf('source=yt_otf') !== -1) return true;
              var path = l.split('?')[0].split('#')[0];
              if (/\.(ts|m4s|vtt|srt|ass|png|jpg|jpeg|webp|gif|bmp|svg|css|js|woff|woff2|ico|ttf|otf|html|htm|php|json|txt)$/.test(path)) return true;
              if (l.indexOf('doubleclick.net') !== -1 || l.indexOf('googlesyndication.com') !== -1 || l.indexOf('/pagead/') !== -1) return true;
              if (/\/(?:ads?|adserv\w*|preroll|pre-roll|midroll|postroll|tvc|vast|vpaid|popunder|banner|banners|sponsor\w*|watermark|bumper|pixel|sprite|sprites|thumb|thumbs|thumbnail|thumbnails|poster|posters|cover|covers|avatar|avatars|logo|logos|icon|icons|teaser|trailer|storyboards?)(?:[\/_\.\-]|$)/.test(path)) return true;
              if (l.indexOf('/init.mp4') !== -1 || l.indexOf('_init.mp4') !== -1 || l.indexOf('-init.mp4') !== -1) return true;
              if (l.indexOf('/blank.mp4') !== -1 || l.indexOf('/empty.mp4') !== -1 || l.indexOf('/silent.mp4') !== -1 || l.indexOf('/dummy.mp4') !== -1 || l.indexOf('/pixel.mp4') !== -1) return true;
              return false;
            }

            function unescapeJsonUrl(raw) {
              if (!raw) return '';
              return raw
                .replace(/\\\//g, '/')
                .replace(/\\u002F/gi, '/')
                .replace(/\\u0026/gi, '&')
                .replace(/\\u0025/gi, '%')
                .replace(/\\u003D/gi, '=')
                .replace(/\\u003F/gi, '?')
                .replace(/&amp;/g, '&')
                .trim();
            }

            function add(url, quality, height, mime, size, isAudio, title, duration, bitrate, compAudioUrl, compAudioMime, compAudioSize, requestHeaders, source) {
              if (!url || typeof url !== 'string') return;
              var clean = unescapeJsonUrl(url);
              if (clean.indexOf('//') === 0) clean = location.protocol + clean;
              if (clean.indexOf('http://') !== 0 && clean.indexOf('https://') !== 0) return;
              if (isJunkUrl(clean)) return;
              clean = stripRangeParams(clean);
              var key = clean + '|' + (compAudioUrl || '');
              var srcTag = source || 'js_scan';
              if (seen[key]) {
                for (var ri = 0; ri < results.length; ri++) {
                  if (results[ri].url === clean) {
                    if (requestHeaders && Object.keys(requestHeaders).length > 0 && (!results[ri].requestHeaders || Object.keys(results[ri].requestHeaders).length === 0)) {
                      results[ri].requestHeaders = requestHeaders;
                    }
                    if ((srcTag === 'hook_ct' || srcTag === 'hook_manifest') && results[ri].source !== 'hook_ct' && results[ri].source !== 'hook_manifest') {
                      results[ri].source = srcTag;
                    }
                    break;
                  }
                }
                return;
              }
              seen[key] = true;
              var finalDur = (isFinite(duration) && duration > 0) ? Math.round(duration) : pageDuration;
              results.push({
                url: clean,
                quality: quality || 'Auto',
                height: height || 0,
                mime: mime || 'video/mp4',
                size: size || -1,
                isAudio: !!isAudio,
                title: title || pageTitle,
                duration: finalDur > 0 ? finalDur : -1,
                bitrate: (isFinite(bitrate) && bitrate > 0) ? Math.round(bitrate) : -1,
                companionAudioUrl: compAudioUrl || '',
                companionAudioMime: compAudioMime || '',
                companionAudioSize: compAudioSize || -1,
                requestHeaders: requestHeaders || {},
                source: srcTag
              });
            }

            function guessQuality(u) {
              var l = u.toLowerCase();
              if (/(?:^|[_\-\/\.])(?:2160p?|4k)(?:$|[_\-\/\.\?])/.test(l)) return ['2160p 4K', 2160];
              if (/(?:^|[_\-\/\.])(?:1440p?|2k)(?:$|[_\-\/\.\?])/.test(l)) return ['1440p 2K', 1440];
              if (/(?:^|[_\-\/\.])(?:1080p?|fhd)(?:$|[_\-\/\.\?])/.test(l)) return ['1080p FHD', 1080];
              if (/(?:^|[_\-\/\.])(?:720p?|hd)(?:$|[_\-\/\.\?])/.test(l)) return ['720p HD', 720];
              if (/(?:^|[_\-\/\.])540p?(?:$|[_\-\/\.\?])/.test(l)) return ['540p', 540];
              if (/(?:^|[_\-\/\.])(?:480p?|sd)(?:$|[_\-\/\.\?])/.test(l)) return ['480p SD', 480];
              if (/(?:^|[_\-\/\.])360p?(?:$|[_\-\/\.\?])/.test(l)) return ['360p', 360];
              if (/(?:^|[_\-\/\.])240p?(?:$|[_\-\/\.\?])/.test(l)) return ['240p', 240];
              if (/(?:^|[_\-\/\.])144p?(?:$|[_\-\/\.\?])/.test(l)) return ['144p', 144];
              return ['Gốc / Auto', 0];
            }

            function parseLabelHeight(lbl, urlFallback) {
              var s = (lbl || '').toString();
              var m = s.match(/(\d{3,4})\s*p?/i);
              if (m) {
                var n = parseInt(m[1], 10);
                if (n >= 144 && n <= 2160) return n;
              }
              return guessQuality(urlFallback || '')[1];
            }

            function formatQualityLabel(rawLabel, height) {
              var clean = (rawLabel || '').toString().trim();
              if (clean && /\d{3,4}p/i.test(clean)) return clean;
              if (height >= 2160) return '2160p 4K';
              if (height >= 1440) return '1440p 2K';
              if (height >= 1080) return '1080p FHD';
              if (height >= 720) return '720p HD';
              if (height >= 480) return '480p SD';
              if (height > 0) return height + 'p';
              if (clean) return clean;
              return 'Gốc / Auto';
            }

            function addFromSourceObj(srcObj, dur, source) {
              if (!srcObj || typeof srcObj !== 'object') return;
              var u = srcObj.file || srcObj.src || srcObj.url || '';
              if (!u || typeof u !== 'string') return;
              var lu = u.toLowerCase();
              var rawType = (srcObj.type || srcObj.mime || '').toLowerCase();
              var isHls = lu.indexOf('.m3u8') !== -1 || rawType.indexOf('mpegurl') !== -1 || rawType === 'hls';
              var isDash = !isHls && (lu.indexOf('.mpd') !== -1 || rawType.indexOf('dash') !== -1);
              var rawLbl = srcObj.label || srcObj.quality || srcObj.res || srcObj.size || '';
              var h = parseInt(srcObj.height, 10) || parseLabelHeight(rawLbl, u);
              var qLbl = isHls ? (h > 0 ? h + 'p (HLS)' : 'HLS Stream') : (isDash ? 'DASH Stream' : formatQualityLabel(rawLbl, h));
              var mime = isHls ? 'application/vnd.apple.mpegurl' : (isDash ? 'application/dash+xml' : (rawType.indexOf('webm') !== -1 || lu.indexOf('.webm') !== -1 ? 'video/webm' : 'video/mp4'));
              add(u, qLbl, h, mime, -1, false, pageTitle, dur || pageDuration, -1, '', '', -1, {}, source || 'player_api');
            }

            function scanDoc(doc) {
              if (!doc) return;
              // 1. HTML5 <video> and <audio> + <source> + data-* attributes
              doc.querySelectorAll('video').forEach(function(v) {
                var h = v.videoHeight || 0;
                var q = h > 0 ? (h + 'p') : 'Video';
                var vd = (isFinite(v.duration) && v.duration > 0) ? Math.round(v.duration) : pageDuration;
                if (v.currentSrc) {
                  var cvq = guessQuality(v.currentSrc);
                  var ch = cvq[1] > 0 ? cvq[1] : h;
                  add(v.currentSrc, ch > 0 ? formatQualityLabel('', ch) : q, ch, v.currentSrc.toLowerCase().indexOf('.m3u8') !== -1 ? 'application/vnd.apple.mpegurl' : 'video/mp4', -1, false, pageTitle, vd, -1, '', '', -1, {}, 'video_tag');
                }
                if (v.src) {
                  var svq = guessQuality(v.src);
                  var sh = svq[1] > 0 ? svq[1] : h;
                  add(v.src, sh > 0 ? formatQualityLabel('', sh) : q, sh, v.src.toLowerCase().indexOf('.m3u8') !== -1 ? 'application/vnd.apple.mpegurl' : 'video/mp4', -1, false, pageTitle, vd, -1, '', '', -1, {}, 'video_tag');
                }
                ['data-src', 'data-video-url', 'data-hls', 'data-file'].forEach(function(attr) {
                  var dv = v.getAttribute(attr);
                  if (dv) addFromSourceObj({ url: dv, type: attr === 'data-hls' ? 'hls' : '' }, vd, 'data_attr');
                });
                var dataSources = v.getAttribute('data-sources');
                if (dataSources && dataSources.charAt(0) === '[') {
                  try {
                    JSON.parse(dataSources).forEach(function(item) { addFromSourceObj(item, vd, 'data_attr'); });
                  } catch (e) {}
                }
                v.querySelectorAll('source').forEach(function(s) {
                  var sq = s.getAttribute('label') || s.getAttribute('size') || s.getAttribute('res') || s.getAttribute('data-res') || s.getAttribute('data-quality') || s.getAttribute('title') || q;
                  var sUrl = s.src || s.getAttribute('src') || s.getAttribute('data-src') || '';
                  var sh = parseLabelHeight(sq, sUrl) || h;
                  add(sUrl, formatQualityLabel(sq, sh), sh, s.type || 'video/mp4', -1, false, pageTitle, vd, -1, '', '', -1, {}, 'video_tag');
                });
              });
              doc.querySelectorAll('audio').forEach(function(a) {
                var ad = (isFinite(a.duration) && a.duration > 0) ? Math.round(a.duration) : pageDuration;
                if (a.currentSrc) add(a.currentSrc, 'Audio', 0, 'audio/mpeg', -1, true, pageTitle, ad, -1, '', '', -1, {}, 'video_tag');
                if (a.src) add(a.src, 'Audio', 0, 'audio/mpeg', -1, true, pageTitle, ad, -1, '', '', -1, {}, 'video_tag');
                a.querySelectorAll('source').forEach(function(s) {
                  add(s.src, 'Audio', 0, s.type || 'audio/mpeg', -1, true, pageTitle, ad, -1, '', '', -1, {}, 'video_tag');
                });
              });

              // 2. OpenGraph / Twitter / Schema.org VideoObject
              doc.querySelectorAll('meta[property="og:video"], meta[property="og:video:secure_url"], meta[name="twitter:player:stream"]').forEach(function(m) {
                if (m.content) {
                  var ogH = parseInt((doc.querySelector('meta[property="og:video:height"]') || {}).content, 10) || 720;
                  var mime = m.content.toLowerCase().indexOf('.m3u8') !== -1 ? 'application/vnd.apple.mpegurl' : 'video/mp4';
                  add(m.content, mime.indexOf('mpegurl') !== -1 ? 'HLS Stream' : (ogH + 'p'), ogH, mime, -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'meta');
                }
              });

              doc.querySelectorAll('script[type="application/ld+json"]').forEach(function(sc) {
                try {
                  var txt = sc.textContent || '';
                  if (!txt || txt.indexOf('contentUrl') === -1) return;
                  var rx = /"contentUrl"\s*:\s*"(https?:[^"]+)"/g;
                  var match;
                  while ((match = rx.exec(txt)) !== null) {
                    var cu = unescapeJsonUrl(match[1]);
                    var q = guessQuality(cu);
                    var isHls = cu.toLowerCase().indexOf('.m3u8') !== -1;
                    var isDash = cu.toLowerCase().indexOf('.mpd') !== -1;
                    var mime = isHls ? 'application/vnd.apple.mpegurl' : (isDash ? 'application/dash+xml' : 'video/mp4');
                    add(cu, isHls ? 'HLS Stream' : (isDash ? 'DASH Stream' : q[0]), q[1], mime, -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'meta');
                  }
                } catch (e) {}
              });

              // Scan server/quality switcher elements that embed direct media URLs in data-* attributes
              doc.querySelectorAll('button, li, div, a').forEach(function(el) {
                ['data-src', 'data-url', 'data-file', 'data-hls', 'data-m3u8'].forEach(function(attr) {
                  var val = el.getAttribute(attr);
                  if (val && /\.(?:m3u8|mpd|mp4|mkv|webm|mov)(?:\?|$)/i.test(val)) {
                    var lbl = (el.getAttribute('data-quality') || el.getAttribute('data-label') || el.getAttribute('data-res') || '').trim();
                    addFromSourceObj({ url: val, label: lbl, type: (attr === 'data-hls' || attr === 'data-m3u8') ? 'hls' : '' }, pageDuration, 'data_attr');
                  }
                });
              });

              // Scan explicit download anchor links (<a href="...mp4|mkv|zip|pdf|apk">)
              doc.querySelectorAll('a[href]').forEach(function(a) {
                var href = a.href || a.getAttribute('href') || '';
                if (!href || href.indexOf('http') !== 0) return;
                var hp = href.toLowerCase().split('?')[0].split('#')[0];
                var mExt = hp.match(/\.(mp4|mkv|webm|mov|avi|flv|m4v|zip|rar|7z|pdf|apk|xapk|iso|epub)$/);
                if (!mExt) return;
                var ext = mExt[1];
                var isDocOrArch = /^(zip|rar|7z|pdf|apk|xapk|iso|epub)$/.test(ext);
                var labelText = (a.getAttribute('download') || a.textContent || '').replace(/\s+/g, ' ').trim().substring(0, 60);
                var mime = isDocOrArch
                  ? (ext === 'pdf' ? 'application/pdf' : 'application/octet-stream')
                  : (ext === 'webm' ? 'video/webm' : (ext === 'mkv' ? 'video/x-matroska' : 'video/mp4'));
                if (isDocOrArch) {
                  add(href, ext.toUpperCase(), 0, mime, -1, false, labelText || pageTitle, -1, -1, '', '', -1, {}, 'anchor');
                } else {
                  var gq = guessQuality(href);
                  add(href, gq[1] > 0 ? gq[0] : ext.toUpperCase(), gq[1], mime, -1, false, labelText || pageTitle, pageDuration, -1, '', '', -1, {}, 'anchor');
                }
              });
            }

            scanDoc(document);

            // Attempt live JS player APIs (JW Player, Video.js)
            try {
              if (typeof window.jwplayer === 'function') {
                var jw = window.jwplayer();
                if (jw && typeof jw.getPlaylist === 'function') {
                  var pl = jw.getPlaylist() || [];
                  pl.forEach(function(item) {
                    var srcs = item.allSources || item.sources || [];
                    srcs.forEach(function(s) { addFromSourceObj(s, item.duration || pageDuration); });
                    if (item.file) addFromSourceObj({ file: item.file, label: '' }, item.duration || pageDuration);
                  });
                }
              }
            } catch (e) {}

            try {
              if (window.videojs && typeof window.videojs.getAllPlayers === 'function') {
                (window.videojs.getAllPlayers() || []).forEach(function(p) {
                  var dur = (typeof p.duration === 'function' && isFinite(p.duration()) && p.duration() > 0) ? Math.round(p.duration()) : pageDuration;
                  var srcs = (typeof p.currentSources === 'function' ? p.currentSources() : []) || [];
                  srcs.forEach(function(s) { addFromSourceObj(s, dur); });
                  if (typeof p.currentSrc === 'function' && p.currentSrc()) {
                    addFromSourceObj({ src: p.currentSrc() }, dur);
                  }
                });
              }
            } catch (e) {}

            // ArtPlayer (popular on Asian/anime streaming sites)
            try {
              if (window.art && window.art.option) {
                var ao = window.art.option;
                if (ao.url) addFromSourceObj({ url: ao.url, type: ao.type || '' }, pageDuration);
                if (window.art.url && window.art.url !== ao.url) addFromSourceObj({ url: window.art.url }, pageDuration);
                if (Array.isArray(ao.quality)) {
                  ao.quality.forEach(function(qi) {
                    if (qi && qi.url) {
                      addFromSourceObj({ url: qi.url, label: qi.html || qi.name || '', type: qi.type || '' }, pageDuration);
                    }
                  });
                }
              }
            } catch (e) {}

            // DPlayer (popular on Asian/anime streaming sites)
            try {
              if (window.dp && window.dp.options && window.dp.options.video) {
                var dv = window.dp.options.video;
                if (dv.url) addFromSourceObj({ url: dv.url, type: dv.type || '' }, pageDuration);
                if (Array.isArray(dv.quality)) {
                  dv.quality.forEach(function(qi) {
                    if (qi && qi.url) {
                      addFromSourceObj({ url: qi.url, label: qi.name || '', type: qi.type || '' }, pageDuration);
                    }
                  });
                }
              }
            } catch (e) {}

            // Hls.js live instance (master URL & ABR levels)
            try {
              if (window.hls) {
                if (window.hls.url) {
                  addFromSourceObj({ url: window.hls.url, type: 'hls' }, pageDuration);
                }
                if (Array.isArray(window.hls.levels)) {
                  window.hls.levels.forEach(function(lv) {
                    if (!lv) return;
                    var lvUrl = Array.isArray(lv.url) ? lv.url[0] : lv.url;
                    if (lvUrl) {
                      var lh = (lv.width && lv.height) ? Math.min(lv.width, lv.height) : (lv.height || 0);
                      add(lvUrl, lh > 0 ? (formatQualityLabel('', lh) + ' (HLS)') : 'HLS Stream', lh, 'application/vnd.apple.mpegurl', -1, false, pageTitle, pageDuration, lv.bitrate || -1);
                    }
                  });
                }
              }
            } catch (e) {}

            // Attempt same-origin iframe DOM scanning
            document.querySelectorAll('iframe').forEach(function(fr) {
              try {
                if (fr.contentDocument) scanDoc(fr.contentDocument);
                if (fr.contentWindow && fr.contentWindow.__dlCapturedMedia) {
                  fr.contentWindow.__dlCapturedMedia.forEach(function(item) {
                    add(item.url, item.quality, item.height, item.mime, item.size, item.isAudio, item.title || pageTitle, item.duration || pageDuration, item.bitrate || -1);
                  });
                }
              } catch (e) {}
            });

            // 3. PerformanceResourceTiming API: captures EVERY media/manifest URL loaded by MSE/hls.js/dash.js/players
            // even BEFORE our JS hook ran!
            if (window.performance && window.performance.getEntriesByType) {
              var perfEntries = window.performance.getEntriesByType('resource') || [];
              for (var pi = Math.max(0, perfEntries.length - 250); pi < perfEntries.length; pi++) {
                var e = perfEntries[pi];
                var u = (e && e.name) ? e.name : '';
                if (!u) continue;
                var lu = u.toLowerCase();
                var path = lu.split('?')[0].split('#')[0];
                if (e.initiatorType === 'img' || e.initiatorType === 'css' || e.initiatorType === 'script' || e.initiatorType === 'link') continue;
                if (isJunkUrl(u)) continue;
                var isHls = path.endsWith('.m3u8') || /[?&](?:format=m3u8|format=hls|type=hls)(?:&|$)/.test(lu) ||
                  path.indexOf('/playlist.m3u') !== -1 || path.indexOf('/master.m3u') !== -1;
                var isDash = path.endsWith('.mpd') || /[?&](?:format=dash|format=mpd|type=dash)(?:&|$)/.test(lu);
                var isVideoFile = /\.(mp4|webm|mov|mkv|m4v)$/.test(path);
                var isAudioFile = /\.(mp3|m4a|aac|flac|wav|ogg)$/.test(path);
                var isGv = lu.indexOf('googlevideo.com/videoplayback') !== -1;
                if (isHls) {
                  var hq = guessQuality(u);
                  add(u, hq[1] > 0 ? (hq[0] + ' (HLS)') : 'HLS Stream', hq[1], 'application/vnd.apple.mpegurl', -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'perf');
                } else if (isDash) {
                  add(u, 'DASH Stream', 0, 'application/dash+xml', -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'perf');
                } else if (isAudioFile) {
                  add(u, 'Audio', 0, 'audio/mpeg', e.transferSize > 50000 ? e.transferSize : -1, true, pageTitle, pageDuration, -1, '', '', -1, {}, 'perf');
                } else if (isVideoFile || isGv) {
                  var q = guessQuality(u);
                  var isAud = lu.indexOf('mime=audio') !== -1 || lu.indexOf('audio_') !== -1;
                  if (e.transferSize > 0 && e.transferSize < 80000 && !isAud) continue;
                  add(u, isAud ? 'Audio' : q[0], isAud ? 0 : q[1], isAud ? 'audio/mp4' : 'video/mp4', e.transferSize > 100000 ? e.transferSize : -1, isAud, pageTitle, pageDuration, -1, '', '', -1, {}, 'perf');
                }
              }
            }

            // 4. YouTube Mobile / Desktop Player Response
            function extractYtPlayerResponse(ytResp, currentYtId) {
              if (!ytResp || !ytResp.streamingData) return;
              var respYtId = (ytResp.videoDetails && ytResp.videoDetails.videoId) ? ytResp.videoDetails.videoId : null;
              if (currentYtId && respYtId && currentYtId !== respYtId) return;
              var ytTitle = (ytResp.videoDetails && ytResp.videoDetails.title) ? ytResp.videoDetails.title : pageTitle;
              var ytDuration = (ytResp.videoDetails && ytResp.videoDetails.lengthSeconds) ? parseInt(ytResp.videoDetails.lengthSeconds, 10) : pageDuration;
              var muxedFormats = ytResp.streamingData.formats || [];
              var adaptiveFormats = ytResp.streamingData.adaptiveFormats || [];

              muxedFormats.forEach(function(f) {
                if (f.url) {
                  var mime = (f.mimeType || 'video/mp4').split(';')[0];
                  var qLabel = f.qualityLabel || (f.height ? f.height + 'p' : 'Video');
                  var fDur = f.approxDurationMs ? Math.round(parseInt(f.approxDurationMs, 10) / 1000) : ytDuration;
                  add(f.url, qLabel, f.height || 0, mime, parseInt(f.contentLength, 10) || -1, false, ytTitle, fDur, f.bitrate || -1);
                }
              });

              var bestAac = null;
              var bestWebmAudio = null;
              adaptiveFormats.forEach(function(f) {
                if (!f.url) return;
                var mime = (f.mimeType || '').split(';')[0];
                if (mime.indexOf('audio/') === 0) {
                  var fDur = f.approxDurationMs ? Math.round(parseInt(f.approxDurationMs, 10) / 1000) : ytDuration;
                  var sz = parseInt(f.contentLength, 10) || -1;
                  var qLabel = 'Audio ' + Math.round((f.bitrate || 128000) / 1000) + 'k';
                  add(f.url, qLabel, 0, mime, sz, true, ytTitle, fDur, f.bitrate || -1);
                  if (mime.indexOf('mp4') !== -1 && (!bestAac || (f.bitrate || 0) > (bestAac.bitrate || 0))) {
                    bestAac = { url: f.url, mime: mime, size: sz, bitrate: f.bitrate || 0 };
                  }
                  if (mime.indexOf('webm') !== -1 && (!bestWebmAudio || (f.bitrate || 0) > (bestWebmAudio.bitrate || 0))) {
                    bestWebmAudio = { url: f.url, mime: mime, size: sz, bitrate: f.bitrate || 0 };
                  }
                }
              });

              adaptiveFormats.forEach(function(f) {
                if (!f.url || !f.height) return;
                var mime = (f.mimeType || '').split(';')[0];
                if (mime.indexOf('video/') !== 0) return;
                var comp = mime.indexOf('mp4') !== -1 ? bestAac : bestWebmAudio;
                if (!comp) return;
                var fDur = f.approxDurationMs ? Math.round(parseInt(f.approxDurationMs, 10) / 1000) : ytDuration;
                var vSz = parseInt(f.contentLength, 10) || -1;
                var totalSz = (vSz > 0 && comp.size > 0) ? (vSz + comp.size) : vSz;
                var qLabel = f.qualityLabel || (f.height + 'p');
                add(f.url, qLabel, f.height || 0, mime, totalSz, false, ytTitle, fDur, (f.bitrate || 0) + (comp.bitrate || 0), comp.url, comp.mime, comp.size);
              });

              if (ytResp.streamingData.hlsManifestUrl) {
                add(ytResp.streamingData.hlsManifestUrl, 'HLS Stream', 720, 'application/vnd.apple.mpegurl', -1, false, ytTitle, ytDuration, -1);
              }
            }

            var urlVidMatch = location.href.match(/[?&]v=([A-Za-z0-9_-]{11})/) || location.pathname.match(/\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{11})/);
            var currentYtId = urlVidMatch ? urlVidMatch[1] : null;
            extractYtPlayerResponse(window.__dlLastYtPlayerResponse, currentYtId);
            extractYtPlayerResponse(window.ytInitialPlayerResponse, currentYtId);
            if (window.ytplayer && window.ytplayer.config && window.ytplayer.config.args && window.ytplayer.config.args.raw_player_response) {
              extractYtPlayerResponse(window.ytplayer.config.args.raw_player_response, currentYtId);
            }

            // 5. TikTok Hydration / SIGI_STATE
            var ttScript = document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__') || document.getElementById('SIGI_STATE');
            if (ttScript && ttScript.textContent) {
              try {
                var raw = ttScript.textContent;
                var ttDurMatch = raw.match(/"duration"\s*:\s*(\d{1,5})/);
                var ttDur = ttDurMatch ? parseInt(ttDurMatch[1], 10) : pageDuration;
                var ttKeys = ['downloadAddr', 'playAddr'];
                ttKeys.forEach(function(k) {
                  var rx = new RegExp('"' + k + '"\\s*:\\s*"(https?:[^"]+)"', 'g');
                  var m;
                  var idx = 0;
                  while ((m = rx.exec(raw)) !== null && idx < 6) {
                    add(m[1], k === 'downloadAddr' ? '1080p / Gốc' : '720p HD', k === 'downloadAddr' ? 1080 : 720, 'video/mp4', -1, false, pageTitle, ttDur, -1);
                    idx++;
                  }
                });
                var hdMatches = raw.match(/https?:\/\/[^"\\]+\.(?:mp4|m3u8)[^"\\]*/g) || [];
                hdMatches.slice(0, 10).forEach(function(u, idx) {
                  var isHls = u.toLowerCase().indexOf('.m3u8') !== -1;
                  add(u, isHls ? 'HLS Stream' : (idx === 0 ? '1080p / HD' : '720p HD'), idx === 0 ? 1080 : 720, isHls ? 'application/vnd.apple.mpegurl' : 'video/mp4', -1, false, pageTitle, ttDur, -1);
                });
              } catch(e) {}
            }

            // 6. Facebook / Instagram / Threads / X / Reddit / Generic inline script scanner
            var host = (location.hostname || '').toLowerCase();
            var scripts = document.querySelectorAll('script');
            for (var sIdx = 0; sIdx < scripts.length; sIdx++) {
              var txt = scripts[sIdx].textContent || '';
              if (!txt || txt.length > 500000) continue;

              // Facebook inline video JSON
              if (host.indexOf('facebook.com') !== -1 || host.indexOf('fb.watch') !== -1) {
                if (txt.indexOf('playable_url') !== -1 || txt.indexOf('browser_native') !== -1 || txt.indexOf('hd_src') !== -1 || txt.indexOf('dash_manifest') !== -1) {
                  var fbDurMs = txt.match(/"playable_duration_ms"\s*:\s*(\d+)/);
                  var fbDur = fbDurMs ? Math.round(parseInt(fbDurMs[1], 10) / 1000) : pageDuration;
                  var fbPatterns = [
                    { key: 'browser_native_hd_url', label: '1080p/720p HD', height: 720 },
                    { key: 'playable_url_quality_hd', label: '720p HD', height: 720 },
                    { key: 'hd_src', label: '720p HD', height: 720 },
                    { key: 'browser_native_sd_url', label: '480p SD', height: 480 },
                    { key: 'playable_url', label: '480p SD', height: 480 },
                    { key: 'sd_src', label: '360p SD', height: 360 }
                  ];
                  fbPatterns.forEach(function(p) {
                    var rx = new RegExp('"' + p.key + '"\\s*:\\s*"(https?:[^"]+)"', 'g');
                    var m;
                    while ((m = rx.exec(txt)) !== null) {
                      add(m[1], p.label, p.height, 'video/mp4', -1, false, pageTitle, fbDur, -1);
                    }
                  });
                }
              }

              // Instagram inline video_versions / video_url
              if (host.indexOf('instagram.com') !== -1 || host.indexOf('threads.net') !== -1) {
                if (txt.indexOf('video_versions') !== -1 || txt.indexOf('video_url') !== -1) {
                  var igRx = /"video_url"\s*:\s*"(https?:[^"]+)"/g;
                  var igm;
                  while ((igm = igRx.exec(txt)) !== null) {
                    add(igm[1], '720p HD', 720, 'video/mp4', -1, false, pageTitle, pageDuration, -1);
                  }
                  var igVerRx = /"height"\s*:\s*(\d{3,4})[^}]{0,200}"url"\s*:\s*"(https?:[^"]+)"/g;
                  var ivm;
                  while ((ivm = igVerRx.exec(txt)) !== null) {
                    var ih = parseInt(ivm[1], 10) || 720;
                    if (ivm[2].indexOf('.mp4') !== -1 || ivm[2].indexOf('cdninstagram') !== -1) {
                      add(ivm[2], ih + 'p', ih, 'video/mp4', -1, false, pageTitle, pageDuration, -1);
                    }
                  }
                }
              }

              // Generic JW Player / Video.js / Plyr / KVS / HLS / DASH / MP4 URLs & labeled quality arrays inside inline scripts
              if (txt.indexOf('.m3u8') !== -1 || txt.indexOf('.mpd') !== -1 ||
                  txt.indexOf('hls_url') !== -1 || txt.indexOf('dash_url') !== -1 ||
                  txt.indexOf('fallback_url') !== -1 || txt.indexOf('video_url') !== -1 ||
                  txt.indexOf('video_alt_url') !== -1 || txt.indexOf('sources') !== -1 ||
                  txt.indexOf('.mp4') !== -1) {
                // First pass: extract labeled source objects like { file: "...mp4", label: "720p" }
                var objRx = /["']?(?:file|src|url)["']?\s*:\s*["'](https?:[^"']+\.(?:m3u8|mpd|mp4|webm)[^"']*)["'][^}]{0,220}?["']?(?:label|res|quality|size|height)["']?\s*:\s*["']?([^"',}\s]+)/gi;
                var om;
                var oCount = 0;
                while ((om = objRx.exec(txt)) !== null && oCount < 24) {
                  addFromSourceObj({ url: om[1], label: om[2] }, pageDuration);
                  oCount++;
                }
                var objRxRev = /["']?(?:label|res|quality|size|height)["']?\s*:\s*["']?([^"',}\s]+)["']?[^}]{0,220}?["']?(?:file|src|url)["']?\s*:\s*["'](https?:[^"']+\.(?:m3u8|mpd|mp4|webm)[^"']*)["']/gi;
                while ((om = objRxRev.exec(txt)) !== null && oCount < 40) {
                  addFromSourceObj({ url: om[2], label: om[1] }, pageDuration);
                  oCount++;
                }

                // Second pass: capture KVS/tube-style video_url_hd / video_alt_url fields
                var namedRx = /["']?(video_url|video_alt_url\d*|video_url_hd|hls_url|dash_url)["']?\s*[:=]\s*["'](https?:[^"']+)["']/gi;
                var nm;
                while ((nm = namedRx.exec(txt)) !== null) {
                  var nKey = nm[1].toLowerCase();
                  var nUrl = unescapeJsonUrl(nm[2]);
                  var nIsHls = nUrl.toLowerCase().indexOf('.m3u8') !== -1 || nKey === 'hls_url';
                  var nIsDash = !nIsHls && (nUrl.toLowerCase().indexOf('.mpd') !== -1 || nKey === 'dash_url');
                  if (nIsHls || nIsDash || nUrl.toLowerCase().indexOf('.mp4') !== -1 || nUrl.toLowerCase().indexOf('.webm') !== -1) {
                    var nLbl = nKey.indexOf('hd') !== -1 ? '720p HD' : '';
                    addFromSourceObj({ url: nUrl, label: nLbl, type: nIsHls ? 'hls' : (nIsDash ? 'dash' : '') }, pageDuration);
                  }
                }

                // Third pass: raw HLS/DASH/MP4/WebM URLs inside inline scripts (skip poster/thumb/share/redirect contexts)
                var genRx = /https?:(?:\\\/|\/){2}[^\s"'<>\\)]*?\.(?:m3u8|mpd|mp4|webm)(?:\?[^\s"'<>\\)]*)?/gi;
                var gm;
                var gCount = 0;
                while ((gm = genRx.exec(txt)) !== null && gCount < 40) {
                  var prevCtx = txt.substring(Math.max(0, gm.index - 32), gm.index).toLowerCase();
                  if (/(?:poster|thumb|image|cover|avatar|icon|logo|share|redirect|banner|sprite)/.test(prevCtx)) continue;
                  var gu = unescapeJsonUrl(gm[0]);
                  var gl = gu.toLowerCase();
                  if (gl.indexOf('.m3u8') !== -1) {
                    var hq2 = guessQuality(gu);
                    add(gu, hq2[1] > 0 ? (hq2[0] + ' (HLS)') : 'HLS Stream', hq2[1], 'application/vnd.apple.mpegurl', -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'script_regex');
                  } else if (gl.indexOf('.mpd') !== -1) {
                    add(gu, 'DASH Stream', 0, 'application/dash+xml', -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'script_regex');
                  } else {
                    var gq = guessQuality(gu);
                    add(gu, gq[0], gq[1], gl.indexOf('.webm') !== -1 ? 'video/webm' : 'video/mp4', -1, false, pageTitle, pageDuration, -1, '', '', -1, {}, 'script_regex');
                  }
                  gCount++;
                }
              }
            }

            // 7. Report captured streams from JS fetch/XHR hook cache (preserving requestHeaders & source!)
            if (window.__dlCapturedMedia && window.__dlCapturedMedia.length > 0) {
              for (var ci = 0; ci < window.__dlCapturedMedia.length; ci++) {
                var item = window.__dlCapturedMedia[ci];
                add(item.url, item.quality, item.height, item.mime, item.size, item.isAudio, item.title || pageTitle, item.duration || pageDuration, item.bitrate || -1, item.companionAudioUrl, item.companionAudioMime, item.companionAudioSize, item.requestHeaders || {}, item.source || 'hook_ct');
              }
            }

            if (results.length > 0 && window.AndroidMediaBridge) {
              window.AndroidMediaBridge.onMediaDetected(JSON.stringify(results), location.href, pageTitle);
            }
          } catch (err) {}
        })();
    """.trimIndent()

    val BROWSER_SPA_AND_PLAYER_HOOK_JS = """
        (function() {
          try {
            if (window.__dlYtHookInstalled) return;
            window.__dlYtHookInstalled = true;
            window.__dlCapturedMedia = [];
            var hookSeen = {};

            function recordHookMedia(arr) {
              if (!arr || !arr.length) return;
              var fresh = [];
              for (var i = 0; i < arr.length; i++) {
                var it = arr[i];
                if (!it || !it.url) continue;
                var key = it.url + '|' + (it.companionAudioUrl || '');
                if (hookSeen[key]) continue;
                hookSeen[key] = true;
                window.__dlCapturedMedia.push(it);
                fresh.push(it);
              }
              if (fresh.length > 0 && window.AndroidMediaBridge) {
                window.AndroidMediaBridge.onMediaDetected(JSON.stringify(fresh), location.href, (document.title || '').trim());
              }
            }

            function unescapeUrl(raw) {
              return (raw || '')
                .replace(/\\\//g, '/')
                .replace(/\\u002F/gi, '/')
                .replace(/\\u0026/gi, '&')
                .replace(/\\u0025/gi, '%')
                .replace(/&amp;/g, '&')
                .trim();
            }

            function guessQ(u) {
              var l = u.toLowerCase();
              if (/(?:^|[_\-\/\.])(?:2160p?|4k)(?:$|[_\-\/\.\?])/.test(l)) return ['2160p 4K', 2160];
              if (/(?:^|[_\-\/\.])(?:1440p?|2k)(?:$|[_\-\/\.\?])/.test(l)) return ['1440p 2K', 1440];
              if (/(?:^|[_\-\/\.])(?:1080p?|fhd)(?:$|[_\-\/\.\?])/.test(l)) return ['1080p FHD', 1080];
              if (/(?:^|[_\-\/\.])(?:720p?|hd)(?:$|[_\-\/\.\?])/.test(l)) return ['720p HD', 720];
              if (/(?:^|[_\-\/\.])540p?(?:$|[_\-\/\.\?])/.test(l)) return ['540p', 540];
              if (/(?:^|[_\-\/\.])(?:480p?|sd)(?:$|[_\-\/\.\?])/.test(l)) return ['480p SD', 480];
              if (/(?:^|[_\-\/\.])360p?(?:$|[_\-\/\.\?])/.test(l)) return ['360p', 360];
              if (/(?:^|[_\-\/\.])240p?(?:$|[_\-\/\.\?])/.test(l)) return ['240p', 240];
              if (/(?:^|[_\-\/\.])144p?(?:$|[_\-\/\.\?])/.test(l)) return ['144p', 144];
              return ['Gốc / Auto', 0];
            }

            function extractHeadersObj(rawHeaders) {
              var out = {};
              try {
                if (!rawHeaders) return out;
                if (typeof Headers !== 'undefined' && rawHeaders instanceof Headers) {
                  rawHeaders.forEach(function(v, k) { if (k && v) out[k] = v; });
                } else if (Array.isArray(rawHeaders)) {
                  for (var hi = 0; hi < rawHeaders.length; hi++) {
                    var pair = rawHeaders[hi];
                    if (Array.isArray(pair) && pair.length >= 2 && pair[0] && pair[1]) {
                      out[String(pair[0])] = String(pair[1]);
                    }
                  }
                } else if (typeof rawHeaders === 'object') {
                  Object.keys(rawHeaders).forEach(function(k) {
                    var v = rawHeaders[k];
                    if (k && v != null && String(v).length > 0) out[k] = String(v);
                  });
                }
              } catch (e) {}
              return out;
            }

            function inspectNetworkResponse(reqUrl, contentType, contentLengthHeader, textGetter, reqHeaders) {
              try {
                var u = (reqUrl || '').toString();
                if (u.indexOf('http://') !== 0 && u.indexOf('https://') !== 0) return;
                var lu = u.toLowerCase();
                var ct = (contentType || '').toLowerCase();
                var clen = parseInt(contentLengthHeader || '', 10);
                var pageTitle = (document.title || '').trim();
                var hdrs = reqHeaders || {};

                // 1. Direct media or manifest detected by Content-Type header (works even for extensionless URLs!)
                var pathOnly = lu.split('?')[0].split('#')[0];
                if (ct.indexOf('mpegurl') !== -1 || pathOnly.endsWith('.m3u8')) {
                  var hq = guessQ(u);
                  var mSrc = ct.indexOf('mpegurl') !== -1 ? 'hook_ct' : 'perf';
                  recordHookMedia([{ url: u, quality: hq[1] > 0 ? (hq[0] + ' (HLS)') : 'HLS Stream', height: hq[1], mime: 'application/vnd.apple.mpegurl', size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: mSrc }]);
                  return;
                }
                if (ct.indexOf('dash+xml') !== -1 || pathOnly.endsWith('.mpd')) {
                  var dSrc = ct.indexOf('dash+xml') !== -1 ? 'hook_ct' : 'perf';
                  recordHookMedia([{ url: u, quality: 'DASH Stream', height: 0, mime: 'application/dash+xml', size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: dSrc }]);
                  return;
                }
                if (ct.indexOf('video/') === 0 && lu.indexOf('ump=1') === -1 && lu.indexOf('sabr=1') === -1) {
                  if (isFinite(clen) && clen > 0 && clen < 80000) return;
                  var vq = guessQ(u);
                  recordHookMedia([{ url: u, quality: vq[0], height: vq[1], mime: ct.split(';')[0], size: (isFinite(clen) && clen > 0) ? clen : -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'hook_ct' }]);
                  return;
                }
                if (ct.indexOf('audio/') === 0 && lu.indexOf('ump=1') === -1 && lu.indexOf('sabr=1') === -1) {
                  if (isFinite(clen) && clen > 0 && clen < 30000) return;
                  recordHookMedia([{ url: u, quality: 'Audio', height: 0, mime: ct.split(';')[0], size: (isFinite(clen) && clen > 0) ? clen : -1, isAudio: true, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'hook_ct' }]);
                  return;
                }

                // 2. YouTube player JSON
                if (lu.indexOf('/youtubei/v1/player') !== -1) {
                  textGetter(handlePlayerJsonText);
                  return;
                }

                // 3. Generic API JSON containing hidden HLS/DASH/MP4/MKV video URLs
                if (ct.indexOf('json') !== -1 || lu.indexOf('graphql') !== -1 || lu.indexOf('/api/') !== -1 || lu.indexOf('config') !== -1) {
                  textGetter(function(txt) {
                    if (!txt || txt.length > 400000) return;
                    if (txt.indexOf('streamingData') !== -1) {
                      handlePlayerJsonText(txt);
                    }
                    if (txt.indexOf('.m3u8') === -1 && txt.indexOf('.mpd') === -1 &&
                        txt.indexOf('video_url') === -1 && txt.indexOf('playable_url') === -1 &&
                        txt.indexOf('playAddr') === -1 && txt.indexOf('hls_url') === -1 &&
                        txt.indexOf('dash_url') === -1 && txt.indexOf('fallback_url') === -1 &&
                        txt.indexOf('video_versions') === -1 && txt.indexOf('browser_native_') === -1 &&
                        txt.indexOf('.mp4') === -1 && txt.indexOf('.mkv') === -1) return;

                    var found = [];
                    var rx = /https?:(?:\\\/|\/){2}[^\s"'<>\\)]*?(?:\.m3u8|\.mpd|\.mp4|\.mkv|\.webm)(?:\?[^\s"'<>\\)]*)?/gi;
                    var m;
                    var cnt = 0;
                    while ((m = rx.exec(txt)) !== null && cnt < 20) {
                      var prevCtx = txt.substring(Math.max(0, m.index - 32), m.index).toLowerCase();
                      if (/(?:poster|thumb|image|cover|avatar|icon|logo|share|redirect|banner|sprite)/.test(prevCtx)) continue;
                      var cu = unescapeUrl(m[0]);
                      var cl = cu.toLowerCase();
                      if (cl.indexOf('doubleclick') !== -1 || cl.indexOf('googlesyndication') !== -1 || cl.indexOf('ump=1') !== -1 || cl.indexOf('sabr=1') !== -1) continue;
                      if (cl.indexOf('.m3u8') !== -1) {
                        found.push({ url: cu, quality: 'HLS Stream', height: 0, mime: 'application/vnd.apple.mpegurl', size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'script_regex' });
                      } else if (cl.indexOf('.mpd') !== -1) {
                        found.push({ url: cu, quality: 'DASH Stream', height: 0, mime: 'application/dash+xml', size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'script_regex' });
                      } else {
                        var q = guessQ(cu);
                        var fm = cl.indexOf('.webm') !== -1 ? 'video/webm' : (cl.indexOf('.mkv') !== -1 ? 'video/x-matroska' : 'video/mp4');
                        found.push({ url: cu, quality: q[0], height: q[1], mime: fm, size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'script_regex' });
                      }
                      cnt++;
                    }
                    if (found.length > 0) recordHookMedia(found);
                  });
                  return;
                }

                // 4. Detect disguised HLS (#EXTM3U) or DASH (<MPD) served via fetch/XHR with fake image/text/octet-stream extension or MIME
                var isStaticSkip = /\.(svg|ico|woff|woff2|css|js|ts|m4s|vtt|srt|ass)$/.test(pathOnly) ||
                  /\/(?:thumb|poster|avatar|logo|icon|banner|sprite)/.test(pathOnly);
                var isDefinitelyWeb = ct.indexOf('text/html') !== -1 || ct.indexOf('text/css') !== -1 || ct.indexOf('javascript') !== -1;
                if (!isDefinitelyWeb && !isStaticSkip && (!isFinite(clen) || clen <= 0 || clen < 512000)) {
                  textGetter(function(txt) {
                    if (!txt || txt.length > 512000) return;
                    var head = txt.replace(/^\uFEFF/, '').trimStart();
                    if (head.indexOf('#EXTM3U') === 0) {
                      var hq2 = guessQ(u);
                      recordHookMedia([{ url: u, quality: hq2[1] > 0 ? (hq2[0] + ' (HLS)') : 'HLS Stream', height: hq2[1], mime: 'application/vnd.apple.mpegurl', size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'hook_manifest' }]);
                    } else if (head.length < 400000 && /<MPD[\s>/]/i.test(head.substring(0, 1024)) && !/<!doctype\s+html|<html\b/i.test(head.substring(0, 256))) {
                      recordHookMedia([{ url: u, quality: 'DASH Stream', height: 0, mime: 'application/dash+xml', size: -1, isAudio: false, title: pageTitle, duration: -1, bitrate: -1, requestHeaders: hdrs, source: 'hook_manifest' }]);
                    }
                  });
                }
              } catch (e) {}
            }

            var lastReportedUrl = '';
            function notifyUrlChange() {
              try {
                var href = location.href || '';
                if (href && href !== lastReportedUrl) {
                  lastReportedUrl = href;
                  window.__dlCapturedMedia = [];
                  hookSeen = {};
                  if (window.AndroidMediaBridge && window.AndroidMediaBridge.onUrlChanged) {
                    window.AndroidMediaBridge.onUrlChanged(href, (document.title || '').trim());
                  }
                }
              } catch (e) {}
            }

            var origPush = history.pushState;
            history.pushState = function() {
              var ret = origPush.apply(this, arguments);
              setTimeout(notifyUrlChange, 50);
              return ret;
            };
            var origReplace = history.replaceState;
            history.replaceState = function() {
              var ret = origReplace.apply(this, arguments);
              setTimeout(notifyUrlChange, 50);
              return ret;
            };
            window.addEventListener('popstate', notifyUrlChange);
            window.addEventListener('yt-navigate-finish', notifyUrlChange);
            window.addEventListener('yt-page-data-updated', notifyUrlChange);

            // Detect when ANY video loads metadata, becomes playable, or starts playing to trigger an immediate rescan
            var lastPlaybackNotify = 0;
            function notifyPlaybackEvent() {
              var now = Date.now();
              if (now - lastPlaybackNotify < 600) return;
              lastPlaybackNotify = now;
              if (window.AndroidMediaBridge && window.AndroidMediaBridge.onPlaybackStarted) {
                window.AndroidMediaBridge.onPlaybackStarted();
              }
            }
            document.addEventListener('play', notifyPlaybackEvent, true);
            document.addEventListener('loadedmetadata', notifyPlaybackEvent, true);
            document.addEventListener('canplay', notifyPlaybackEvent, true);

            function handlePlayerJsonText(text) {
              try {
                if (!text || text.indexOf('streamingData') === -1) return;
                var data = JSON.parse(text);
                if (data && data.streamingData) {
                  window.__dlLastYtPlayerResponse = data;
                  var results = [];
                  var ytTitle = (data.videoDetails && data.videoDetails.title) ? data.videoDetails.title : (document.title || '').trim();
                  var ytDuration = (data.videoDetails && data.videoDetails.lengthSeconds) ? parseInt(data.videoDetails.lengthSeconds, 10) : -1;
                  var muxed = data.streamingData.formats || [];
                  var adaptive = data.streamingData.adaptiveFormats || [];
                  muxed.forEach(function(f) {
                    if (f.url && f.url.indexOf('ump=1') === -1 && f.url.indexOf('sabr=1') === -1) {
                      var mime = (f.mimeType || 'video/mp4').split(';')[0];
                      results.push({ url: f.url, quality: f.qualityLabel || (f.height ? f.height + 'p' : 'Video'), height: f.height || 0, mime: mime, size: parseInt(f.contentLength, 10) || -1, isAudio: false, title: ytTitle, duration: ytDuration, bitrate: f.bitrate || -1 });
                    }
                  });
                  var bestAac = null;
                  var bestWebm = null;
                  adaptive.forEach(function(f) {
                    if (!f.url || f.url.indexOf('ump=1') !== -1 || f.url.indexOf('sabr=1') !== -1) return;
                    var mime = (f.mimeType || '').split(';')[0];
                    if (mime.indexOf('audio/') === 0) {
                      var sz = parseInt(f.contentLength, 10) || -1;
                      results.push({ url: f.url, quality: 'Audio ' + Math.round((f.bitrate || 128000) / 1000) + 'k', height: 0, mime: mime, size: sz, isAudio: true, title: ytTitle, duration: ytDuration, bitrate: f.bitrate || -1 });
                      if (mime.indexOf('mp4') !== -1 && (!bestAac || (f.bitrate || 0) > (bestAac.bitrate || 0))) bestAac = { url: f.url, mime: mime, size: sz, bitrate: f.bitrate || 0 };
                      if (mime.indexOf('webm') !== -1 && (!bestWebm || (f.bitrate || 0) > (bestWebm.bitrate || 0))) bestWebm = { url: f.url, mime: mime, size: sz, bitrate: f.bitrate || 0 };
                    }
                  });
                  adaptive.forEach(function(f) {
                    if (!f.url || !f.height || f.url.indexOf('ump=1') !== -1 || f.url.indexOf('sabr=1') !== -1) return;
                    var mime = (f.mimeType || '').split(';')[0];
                    if (mime.indexOf('video/') !== 0) return;
                    var comp = mime.indexOf('mp4') !== -1 ? bestAac : bestWebm;
                    if (!comp) return;
                    var vSz = parseInt(f.contentLength, 10) || -1;
                    results.push({ url: f.url, quality: f.qualityLabel || (f.height + 'p'), height: f.height || 0, mime: mime, size: (vSz > 0 && comp.size > 0) ? (vSz + comp.size) : vSz, isAudio: false, title: ytTitle, duration: ytDuration, bitrate: (f.bitrate || 0) + (comp.bitrate || 0), companionAudioUrl: comp.url, companionAudioMime: comp.mime, companionAudioSize: comp.size });
                  });
                  if (data.streamingData.hlsManifestUrl) {
                    results.push({ url: data.streamingData.hlsManifestUrl, quality: 'HLS Stream', height: 720, mime: 'application/vnd.apple.mpegurl', size: -1, isAudio: false, title: ytTitle, duration: ytDuration, bitrate: -1 });
                  }
                  if (results.length > 0) recordHookMedia(results);
                }
              } catch (e) {}
            }

            if (window.fetch) {
              var origFetch = window.fetch;
              window.fetch = function(input, init) {
                var reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                var reqHeaders = {};
                try {
                  if (input && typeof input === 'object' && input.headers) {
                    var ih = extractHeadersObj(input.headers);
                    Object.keys(ih).forEach(function(k) { reqHeaders[k] = ih[k]; });
                  }
                  if (init && init.headers) {
                    var inh = extractHeadersObj(init.headers);
                    Object.keys(inh).forEach(function(k) { reqHeaders[k] = inh[k]; });
                  }
                } catch (e) {}
                var promise = origFetch.apply(this, arguments);
                promise.then(function(resp) {
                  try {
                    var ct = resp.headers ? (resp.headers.get('content-type') || '') : '';
                    var cl = resp.headers ? (resp.headers.get('content-length') || '') : '';
                    var finalUrl = resp.url || reqUrl;
                    inspectNetworkResponse(finalUrl, ct, cl, function(cb) {
                      try { resp.clone().text().then(cb).catch(function(){}); } catch (e) {}
                    }, reqHeaders);
                  } catch (e) {}
                }).catch(function() {});
                return promise;
              };
            }

            var origOpen = XMLHttpRequest.prototype.open;
            var origSetHeader = XMLHttpRequest.prototype.setRequestHeader;
            var origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
              this.__dlUrl = (url || '').toString();
              this.__dlReqHeaders = {};
              return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
              try {
                if (!this.__dlReqHeaders) this.__dlReqHeaders = {};
                if (name && value != null) this.__dlReqHeaders[String(name)] = String(value);
              } catch (e) {}
              return origSetHeader.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function() {
              var xhr = this;
              xhr.addEventListener('load', function() {
                try {
                  var ct = xhr.getResponseHeader('content-type') || '';
                  var cl = xhr.getResponseHeader('content-length') || '';
                  var finalUrl = xhr.responseURL || xhr.__dlUrl || '';
                  var hdrs = xhr.__dlReqHeaders || {};
                  inspectNetworkResponse(finalUrl, ct, cl, function(cb) {
                    try {
                      if (!xhr.responseType || xhr.responseType === '' || xhr.responseType === 'text') {
                        cb(xhr.responseText || '');
                      }
                    } catch (e) {}
                  }, hdrs);
                } catch (e) {}
              });
              return origSend.apply(this, arguments);
            };
          } catch (err) {}
        })();
    """.trimIndent()
}
