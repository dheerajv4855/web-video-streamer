package com.zapvideostreamer.core.sniff

import org.json.JSONObject

object MediaProbeScriptBuilder {
    const val BRIDGE_NAME = "wvcSniff"

    fun build(bridgeName: String = BRIDGE_NAME): String =
        SCRIPT_TEMPLATE.replace("__BRIDGE_NAME__", JSONObject.quote(bridgeName))

    private val SCRIPT_TEMPLATE =
        """
(function() {
  'use strict';
  if (window.__wvcMediaProbeInstalled) return;
  window.__wvcMediaProbeInstalled = true;

  var BRIDGE_NAME = __BRIDGE_NAME__;
  var MEDIA_EXTENSIONS = ['.m3u8', '.m3u', '.mpd', '.mp4', '.m4v', '.webm', '.mkv', '.mov', '.flv', '.mp3', '.m4a', '.aac', '.ogg', '.wav', '.flac', '.vtt', '.srt'];
  var MEDIA_MIME_HINTS = ['mpegurl', 'dash+xml', 'video/', 'audio/', 'text/vtt', 'subrip', 'iso.segment'];
  var reported = {};
  var mediaSourceBlobUrls = (typeof WeakMap !== 'undefined') ? new WeakMap() : null;

  function report(payload) {
    try {
      var bridge = window[BRIDGE_NAME];
      if (!bridge || typeof bridge.report !== 'function') return;
      bridge.report(JSON.stringify(payload));
    } catch (e) {}
  }

  function reportOnce(key, payload) {
    if (reported[key]) return;
    reported[key] = true;
    report(payload);
  }

  function absUrl(value) {
    try {
      if (!value) return '';
      return new URL(String(value), location.href).href;
    } catch (e) {
      return String(value);
    }
  }

  function isMediaUrl(url) {
    try {
      var path = String(url).toLowerCase().split('#')[0].split('?')[0];
      for (var i = 0; i < MEDIA_EXTENSIONS.length; i++) {
        var ext = MEDIA_EXTENSIONS[i];
        if (path.length >= ext.length && path.indexOf(ext, path.length - ext.length) !== -1) return true;
      }
    } catch (e) {}
    return false;
  }

  function isMediaMime(mime) {
    try {
      if (!mime) return false;
      var value = String(mime).toLowerCase();
      for (var i = 0; i < MEDIA_MIME_HINTS.length; i++) {
        if (value.indexOf(MEDIA_MIME_HINTS[i]) !== -1) return true;
      }
    } catch (e) {}
    return false;
  }

  function headersToObject(headers) {
    var out = {};
    if (!headers) return out;
    try {
      if (typeof Headers !== 'undefined' && headers instanceof Headers) {
        headers.forEach(function(value, key) { out[String(key)] = String(value); });
        return out;
      }
      if (Array.isArray(headers)) {
        for (var i = 0; i < headers.length; i++) {
          var pair = headers[i];
          if (pair && pair.length >= 2) out[String(pair[0])] = String(pair[1]);
        }
        return out;
      }
      if (typeof headers === 'object') {
        Object.keys(headers).forEach(function(key) {
          if (headers[key] != null) out[String(key)] = String(headers[key]);
        });
      }
    } catch (e) {}
    return out;
  }

  if (window.fetch) {
    var originalFetch = window.fetch;
    window.fetch = function(input, init) {
      var requestUrl = '';
      var method = 'GET';
      var requestHeaders = {};
      try {
        requestUrl = (typeof input === 'string') ? input : ((input && input.url) ? input.url : String(input));
        method = (init && init.method) || (input && input.method) || 'GET';
        requestHeaders = headersToObject((init && init.headers) || (input && input.headers));
      } catch (e) {}
      var absolute = absUrl(requestUrl);
      if (isMediaUrl(absolute)) {
        reportOnce('fetch-request|' + absolute + '|' + method, {
          kind: 'fetch',
          url: absolute,
          method: method,
          headers: requestHeaders,
          title: document.title
        });
      }
      var promise = originalFetch.apply(this, arguments);
      try {
        if (promise && typeof promise.then === 'function') {
          promise.then(function(response) {
            try {
              var contentType = (response && response.headers && response.headers.get) ? response.headers.get('content-type') : null;
              if (isMediaUrl(absolute) || isMediaMime(contentType)) {
                reportOnce('fetch-response|' + absolute + '|' + (contentType || ''), {
                  kind: 'fetch',
                  url: absolute,
                  method: method,
                  headers: requestHeaders,
                  contentType: contentType,
                  title: document.title
                });
              }
            } catch (e) {}
          }, function() {});
        }
      } catch (e) {}
      return promise;
    };
  }

  if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
    var originalOpen = XMLHttpRequest.prototype.open;
    var originalSend = XMLHttpRequest.prototype.send;
    var originalSetHeader = XMLHttpRequest.prototype.setRequestHeader;
    XMLHttpRequest.prototype.open = function(method, url) {
      try {
        this.__wvcMethod = method;
        this.__wvcUrl = absUrl(url);
        this.__wvcHeaders = {};
      } catch (e) {}
      return originalOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
      try {
        if (this.__wvcHeaders) this.__wvcHeaders[String(name)] = String(value);
      } catch (e) {}
      return originalSetHeader.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function() {
      try {
        var xhr = this;
        if (xhr.__wvcUrl && isMediaUrl(xhr.__wvcUrl)) {
          reportOnce('xhr-request|' + xhr.__wvcUrl + '|' + (xhr.__wvcMethod || 'GET'), {
            kind: 'xhr',
            url: xhr.__wvcUrl,
            method: xhr.__wvcMethod || 'GET',
            headers: xhr.__wvcHeaders || {},
            title: document.title
          });
        }
        xhr.addEventListener('loadend', function() {
          try {
            var contentType = null;
            try { contentType = xhr.getResponseHeader('content-type'); } catch (e) {}
            var finalUrl = absUrl(xhr.responseURL || xhr.__wvcUrl || '');
            if (finalUrl && (isMediaUrl(finalUrl) || isMediaMime(contentType))) {
              reportOnce('xhr-response|' + finalUrl + '|' + (contentType || ''), {
                kind: 'xhr',
                url: finalUrl,
                method: xhr.__wvcMethod || 'GET',
                headers: xhr.__wvcHeaders || {},
                contentType: contentType,
                title: document.title
              });
            }
          } catch (e) {}
        });
      } catch (e) {}
      return originalSend.apply(this, arguments);
    };
  }

  if (window.URL && URL.createObjectURL) {
    var originalCreateObjectURL = URL.createObjectURL;
    URL.createObjectURL = function(object) {
      var url = originalCreateObjectURL.apply(URL, arguments);
      try {
        if (mediaSourceBlobUrls && typeof MediaSource !== 'undefined' && object instanceof MediaSource) {
          mediaSourceBlobUrls.set(object, url);
        }
      } catch (e) {}
      return url;
    };
  }

  if (window.MediaSource && MediaSource.prototype && MediaSource.prototype.addSourceBuffer) {
    var originalAddSourceBuffer = MediaSource.prototype.addSourceBuffer;
    MediaSource.prototype.addSourceBuffer = function(mime) {
      try {
        var blobUrl = mediaSourceBlobUrls ? (mediaSourceBlobUrls.get(this) || null) : null;
        reportOnce('mediasource|' + (blobUrl || '') + '|' + mime, {
          kind: 'mediaSource',
          blobUrl: blobUrl,
          mime: String(mime),
          title: document.title
        });
      } catch (e) {}
      return originalAddSourceBuffer.apply(this, arguments);
    };
  }

  function wrapMethod(target, name, before) {
    if (!target || !target[name] || target[name].__wvcWrapped) return;
    var original = target[name];
    var wrapped = function() {
      try { before.apply(this, arguments); } catch (e) {}
      return original.apply(this, arguments);
    };
    wrapped.__wvcWrapped = true;
    try { target[name] = wrapped; } catch (e) {}
  }

  function reportPlayer(player, url) {
    try {
      if (!url) return;
      var absolute = absUrl(url);
      reportOnce('player|' + player + '|' + absolute, {
        kind: 'player',
        player: player,
        url: absolute,
        title: document.title
      });
    } catch (e) {}
  }

  function watchGlobal(name, handler) {
    try {
      var existing = window[name];
      if (existing) {
        handler(existing);
        return;
      }
      var stored;
      Object.defineProperty(window, name, {
        configurable: true,
        get: function() { return stored; },
        set: function(value) {
          stored = value;
          try { handler(value); } catch (e) {}
        }
      });
    } catch (e) {}
  }

  watchGlobal('Hls', function(Hls) {
    if (!Hls || !Hls.prototype) return;
    wrapMethod(Hls.prototype, 'loadSource', function(source) {
      if (typeof source === 'string') reportPlayer('hls.js', source);
    });
  });

  watchGlobal('dashjs', function(dashjs) {
    if (!dashjs || !dashjs.MediaPlayer) return;
    var mediaPlayer = dashjs.MediaPlayer;
    if (mediaPlayer.prototype) {
      wrapMethod(mediaPlayer.prototype, 'initialize', function(view, source) {
        if (typeof source === 'string') reportPlayer('dash.js', source);
      });
      wrapMethod(mediaPlayer.prototype, 'attachSource', function(source) {
        if (typeof source === 'string') reportPlayer('dash.js', source);
      });
    }
  });

  watchGlobal('shaka', function(shaka) {
    if (!shaka || !shaka.Player || !shaka.Player.prototype) return;
    wrapMethod(shaka.Player.prototype, 'load', function(source) {
      var uri = null;
      try {
        uri = (typeof source === 'string') ? source : (source && (source.uri || source.url));
      } catch (e) {}
      if (uri) reportPlayer('shaka', uri);
    });
  });

  function reportTrack(track) {
    try {
      var src = track.getAttribute('src') || track.src || '';
      if (!src) return;
      var absolute = absUrl(src);
      reportOnce('track|' + absolute + '|' + (track.label || '') + '|' + (track.srclang || ''), {
        kind: 'track',
        src: absolute,
        label: track.label || '',
        language: track.srclang || '',
        trackKind: track.kind || '',
        title: track.label || document.title
      });
    } catch (e) {}
  }

  function scanMedia() {
    try {
      var elements = document.querySelectorAll('video, audio');
      for (var i = 0; i < elements.length; i++) {
        var el = elements[i];
        var src = el.currentSrc || el.getAttribute('src') || '';
        if (!src) {
          var source = el.querySelector('source');
          if (source) src = source.src || source.getAttribute('src') || '';
        }
        var poster = el.getAttribute('poster') || '';
        var duration = null;
        try {
          if (typeof el.duration === 'number' && isFinite(el.duration) && el.duration > 0) duration = el.duration;
        } catch (e) {}
        if (src) {
          var absolute = absUrl(src);
          var posterAbsolute = poster ? absUrl(poster) : null;
          var key = 'video|' + absolute + '|' + (posterAbsolute || '') + '|' + duration;
          reportOnce(key, {
            kind: 'video',
            src: absolute,
            currentSrc: el.currentSrc ? absUrl(el.currentSrc) : '',
            poster: posterAbsolute,
            duration: duration,
            title: document.title,
            tag: el.tagName.toLowerCase()
          });
        }
        if (el.tagName && el.tagName.toLowerCase() === 'video') {
          var nestedTracks = el.querySelectorAll('track');
          for (var j = 0; j < nestedTracks.length; j++) reportTrack(nestedTracks[j]);
        }
      }
      var allTracks = document.querySelectorAll('track');
      for (var k = 0; k < allTracks.length; k++) reportTrack(allTracks[k]);
    } catch (e) {}
  }

  window.__wvcMediaProbe = { scan: scanMedia };

  try {
    document.addEventListener('DOMContentLoaded', scanMedia, true);
    window.addEventListener('load', scanMedia, true);
    document.addEventListener('loadedmetadata', scanMedia, true);
    document.addEventListener('durationchange', scanMedia, true);
    document.addEventListener('play', scanMedia, true);
  } catch (e) {}

  var scanDelays = [500, 1500, 4000, 8000, 15000];
  for (var d = 0; d < scanDelays.length; d++) {
    setTimeout(scanMedia, scanDelays[d]);
  }

  if (typeof MutationObserver !== 'undefined') {
    try {
      var scanTimer = null;
      var observer = new MutationObserver(function() {
        if (scanTimer) return;
        scanTimer = setTimeout(function() {
          scanTimer = null;
          scanMedia();
        }, 500);
      });
      observer.observe(document.documentElement || document, { childList: true, subtree: true });
    } catch (e) {}
  }

  scanMedia();
})();
        """.trimIndent()
}
