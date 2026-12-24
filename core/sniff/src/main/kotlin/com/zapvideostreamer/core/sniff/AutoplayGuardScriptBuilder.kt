package com.zapvideostreamer.core.sniff

object AutoplayGuardScriptBuilder {
    fun build(): String = SCRIPT

    private val SCRIPT =
        """
(function() {
  'use strict';
  if (window.__wvcAutoplayGuardInstalled) return;
  window.__wvcAutoplayGuardInstalled = true;
  var lastGestureAt = 0;
  var gestureWindowMs = 1000;
  function markGesture(event) {
    if (event && event.isTrusted === false) return;
    lastGestureAt = Date.now();
  }
  var gestureEvents = ['pointerdown', 'mousedown', 'touchstart', 'touchend', 'click', 'keydown'];
  for (var i = 0; i < gestureEvents.length; i++) {
    try {
      window.addEventListener(gestureEvents[i], markGesture, { capture: true, passive: true });
    } catch (e) {}
  }
  function hasRecentGesture() {
    return lastGestureAt > 0 && (Date.now() - lastGestureAt) <= gestureWindowMs;
  }
  function guardMedia(media) {
    if (!media || media.__wvcAutoplayGuarded) return;
    media.__wvcAutoplayGuarded = true;
    try {
      if (!media.paused && !hasRecentGesture()) media.pause();
    } catch (e) {}
    try {
      media.addEventListener('play', function() {
        if (!hasRecentGesture()) {
          try {
            media.pause();
          } catch (e) {}
        }
      }, true);
    } catch (e) {}
  }
  function scan(root) {
    if (!root) return;
    try {
      if (root.nodeName && (root.nodeName === 'VIDEO' || root.nodeName === 'AUDIO')) {
        guardMedia(root);
      }
      if (root.querySelectorAll) {
        var mediaElements = root.querySelectorAll('video, audio');
        for (var i = 0; i < mediaElements.length; i++) {
          guardMedia(mediaElements[i]);
        }
      }
    } catch (e) {}
  }
  function start() {
    scan(document);
    try {
      if (window.MutationObserver && document.documentElement) {
        var observer = new MutationObserver(function(mutations) {
          for (var i = 0; i < mutations.length; i++) {
            var added = mutations[i].addedNodes;
            for (var j = 0; j < added.length; j++) {
              scan(added[j]);
            }
          }
        });
        observer.observe(document.documentElement, { childList: true, subtree: true });
      }
    } catch (e) {}
  }
  try {
    if (document.readyState === 'loading') {
      scan(document);
      document.addEventListener('DOMContentLoaded', start, { once: true });
    } else {
      start();
    }
  } catch (e) {}
})();
        """.trimIndent()
}
