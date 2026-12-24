package com.zapvideostreamer.core.adblock.inject

data class ScriptletOptions(
    val blockPopups: Boolean = true,
    val suppressDialogs: Boolean = true,
    val suppressBeforeUnload: Boolean = true,
    val antiAdblock: Boolean = true,
) {
    val anyEnabled: Boolean
        get() = blockPopups || suppressDialogs || suppressBeforeUnload || antiAdblock

    companion object {
        val Disabled =
            ScriptletOptions(
                blockPopups = false,
                suppressDialogs = false,
                suppressBeforeUnload = false,
                antiAdblock = false,
            )
    }
}

object ScriptletLibrary {
    fun build(options: ScriptletOptions): String {
        if (!options.anyEnabled) return ""
        val blocks = mutableListOf<String>()
        if (options.blockPopups) {
            blocks += POPUP_BLOCK
        }
        if (options.suppressDialogs) {
            blocks += DIALOG_SUPPRESSION
        }
        if (options.suppressBeforeUnload) {
            blocks += BEFORE_UNLOAD_SUPPRESSION
        }
        if (options.antiAdblock) {
            blocks += ANTI_ADBLOCK
        }
        return """
            (function(){
            'use strict';
            try {
            ${blocks.joinToString("\n")}
            } catch (e) {}
            })();
            """.trimIndent()
    }

    private val POPUP_BLOCK =
        """
        try {
          window.open = function() { return null; };
        } catch (e) {}
        """.trimIndent()

    private val DIALOG_SUPPRESSION =
        """
        try { window.alert = function() {}; } catch (e) {}
        try { window.confirm = function() { return false; }; } catch (e) {}
        try { window.prompt = function() { return null; }; } catch (e) {}
        """.trimIndent()

    private val BEFORE_UNLOAD_SUPPRESSION =
        """
        try { window.onbeforeunload = null; } catch (e) {}
        try {
          window.addEventListener('beforeunload', function(event) { event.stopImmediatePropagation(); }, true);
          window.addEventListener('unload', function(event) { event.stopImmediatePropagation(); }, true);
        } catch (e) {}
        """.trimIndent()

    private val ANTI_ADBLOCK =
        """
        try {
          if (!window.adsbygoogle) {
            window.adsbygoogle = { push: function() {}, loaded: true };
          }
        } catch (e) {}
        try {
          if (!window.googletag) {
            window.googletag = {
              cmd: [],
              pubads: function() {
                return {
                  addEventListener: function() {},
                  enableServices: function() {},
                  refresh: function() {},
                  clear: function() {},
                  setTargeting: function() {}
                };
              },
              defineSlot: function() {
                return {
                  addService: function() { return this; },
                  setTargeting: function() { return this; }
                };
              },
              display: function() {},
              enableServices: function() {},
              destroySlots: function() {}
            };
          }
        } catch (e) {}
        try {
          Object.defineProperty(window, 'canRunAds', {
            get: function() { return true; },
            configurable: true
          });
        } catch (e) {}
        """.trimIndent()
}
