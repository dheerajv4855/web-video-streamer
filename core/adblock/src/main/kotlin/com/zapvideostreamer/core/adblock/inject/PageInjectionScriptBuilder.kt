package com.zapvideostreamer.core.adblock.inject

import com.zapvideostreamer.core.adblock.engine.CosmeticResources
import org.json.JSONArray
import org.json.JSONObject

object PageInjectionScriptBuilder {
    const val BRIDGE_NAME = "wvcAdblock"

    fun build(
        cosmeticResources: CosmeticResources,
        options: ScriptletOptions = ScriptletOptions(),
        includeCosmetic: Boolean = true,
        includeEngineScriptlets: Boolean = true,
        genericSelectorsEnabled: Boolean = includeCosmetic && !cosmeticResources.generichide,
        bridgeName: String = BRIDGE_NAME,
    ): String {
        val parts = mutableListOf<String>()
        val ownScriptlets = ScriptletLibrary.build(options)
        if (ownScriptlets.isNotBlank()) {
            parts += ownScriptlets
        }
        if (includeEngineScriptlets && cosmeticResources.injectedScript.isNotBlank()) {
            parts += cosmeticResources.injectedScript
        }
        val hasCosmeticWork =
            includeCosmetic &&
                (cosmeticResources.hideSelectors.isNotEmpty() || genericSelectorsEnabled)
        if (hasCosmeticWork) {
            parts +=
                cosmeticScript(
                    selectors = cosmeticResources.hideSelectors,
                    genericSelectorsEnabled = genericSelectorsEnabled,
                    bridgeName = bridgeName,
                )
        }
        return parts.joinToString("\n")
    }

    private fun cosmeticScript(
        selectors: List<String>,
        genericSelectorsEnabled: Boolean,
        bridgeName: String,
    ): String {
        val selectorsJson = JSONArray(selectors).toString()
        val bridgeJson = JSONObject.quote(bridgeName)
        return COSMETIC_SCRIPT_TEMPLATE
            .replace("__SELECTORS__", selectorsJson)
            .replace("__BRIDGE_NAME__", bridgeJson)
            .replace("__GENERIC_ENABLED__", genericSelectorsEnabled.toString())
    }

    private val COSMETIC_SCRIPT_TEMPLATE =
        """
(function() {
  'use strict';
  var BRIDGE_NAME = __BRIDGE_NAME__;
  var GENERIC_ENABLED = __GENERIC_ENABLED__;
  var STYLE_ID = 'wvc-adblock-style';
  var selectors = __SELECTORS__.slice();
  var styleEl = null;
  var seen = (typeof WeakSet !== 'undefined') ? new WeakSet() : null;
  var scanTimer = null;

  function bridge() {
    try { return window[BRIDGE_NAME] || null; } catch (e) { return null; }
  }

  function buildCss() {
    var out = [];
    for (var i = 0; i < selectors.length; i++) {
      out.push(selectors[i] + ' { display: none !important; }');
    }
    return out.join('\n');
  }

  function render() {
    var host = document.head || document.documentElement;
    if (!host) return;
    if (!styleEl || !styleEl.isConnected) {
      styleEl = document.getElementById(STYLE_ID);
      if (!styleEl) {
        styleEl = document.createElement('style');
        styleEl.id = STYLE_ID;
        styleEl.type = 'text/css';
      }
      host.appendChild(styleEl);
    }
    var css = buildCss();
    if (styleEl.textContent !== css) {
      styleEl.textContent = css;
    }
  }

  function addSelectors(newSelectors) {
    var changed = false;
    for (var i = 0; i < newSelectors.length; i++) {
      var selector = newSelectors[i];
      if (typeof selector === 'string' && selector && selectors.indexOf(selector) === -1) {
        selectors.push(selector);
        changed = true;
      }
    }
    if (changed) render();
    return changed;
  }

  function reportHidden() {
    var api = bridge();
    if (!api || !api.recordCosmeticHidden) return;
    var added = 0;
    for (var i = 0; i < selectors.length; i++) {
      var nodes = null;
      try { nodes = document.querySelectorAll(selectors[i]); } catch (e) { nodes = null; }
      if (!nodes) continue;
      for (var j = 0; j < nodes.length; j++) {
        var element = nodes[j];
        if (seen) {
          if (!seen.has(element)) {
            seen.add(element);
            added++;
          }
        } else {
          added++;
        }
      }
    }
    if (added > 0) {
      try { api.recordCosmeticHidden(added); } catch (e) {}
    }
  }

  function scanGeneric() {
    if (!GENERIC_ENABLED) return;
    var api = bridge();
    if (!api || !api.getGenericSelectors) return;
    try {
      var classes = [];
      var ids = [];
      var classNodes = document.querySelectorAll('[class]');
      var classLimit = Math.min(classNodes.length, 2000);
      for (var i = 0; i < classLimit; i++) {
        var parts = (classNodes[i].className || '').toString().split(/\s+/);
        for (var j = 0; j < parts.length; j++) {
          if (parts[j] && classes.indexOf(parts[j]) === -1) classes.push(parts[j]);
        }
      }
      var idNodes = document.querySelectorAll('[id]');
      var idLimit = Math.min(idNodes.length, 2000);
      for (var k = 0; k < idLimit; k++) {
        var id = idNodes[k].id;
        if (id && ids.indexOf(id) === -1) ids.push(id);
      }
      if (classes.length === 0 && ids.length === 0) return;
      var raw = api.getGenericSelectors(JSON.stringify(classes), JSON.stringify(ids));
      if (!raw) return;
      var generic = JSON.parse(raw);
      if (generic && generic.length) addSelectors(generic);
    } catch (e) {}
  }

  function scheduleScan() {
    if (scanTimer) return;
    scanTimer = setTimeout(function() {
      scanTimer = null;
      scanGeneric();
      reportHidden();
    }, 150);
  }

  function start() {
    render();
    scanGeneric();
    reportHidden();
    if (typeof MutationObserver !== 'undefined') {
      try {
        var observer = new MutationObserver(function() {
          render();
          scheduleScan();
        });
        observer.observe(document.documentElement || document, { childList: true, subtree: true });
      } catch (e) {}
    }
    try {
      window.addEventListener('load', function() {
        scanGeneric();
        reportHidden();
      });
    } catch (e) {}
  }

  try { render(); } catch (e) {}
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', start, { once: true });
  } else {
    start();
  }
})();
        """.trimIndent()
}
