use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::resources::Resource;
use adblock::Engine;
use anyhow::{anyhow, Result};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use serde_json::{json, Value};
use std::collections::HashSet;
use std::sync::RwLock;

struct EngineState {
    engine: Engine,
    resources: Vec<Resource>,
}

type SharedState = RwLock<EngineState>;

fn state_from_ptr(ptr: jlong) -> Option<&'static SharedState> {
    if ptr == 0 {
        None
    } else {
        Some(unsafe { &*(ptr as *const SharedState) })
    }
}

fn read_string(env: &mut JNIEnv, value: &JString) -> Result<String> {
    Ok(env.get_string(value)?.into())
}

fn build_engine(rules: &str, resources: &[Resource]) -> Engine {
    let mut set = FilterSet::new(false);
    set.add_filter_list(rules.to_string(), ParseOptions::default());
    let mut engine = Engine::new_with_filter_set(set);
    engine.use_resources(resources.to_vec());
    engine
}

fn new_engine_state() -> EngineState {
    EngineState {
        engine: Engine::default(),
        resources: Vec::new(),
    }
}

fn throw_runtime(env: &mut JNIEnv, message: String) {
    let _ = env.throw_new("java/lang/RuntimeException", message);
}

fn parse_string_array(json: &str) -> Result<Vec<String>> {
    Ok(serde_json::from_str::<Vec<String>>(json)?)
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeCreate(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    Box::into_raw(Box::new(RwLock::new(new_engine_state()))) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeDestroy(
    _env: JNIEnv,
    _class: JClass,
    ptr: jlong,
) {
    if ptr != 0 {
        unsafe {
            drop(Box::from_raw(ptr as *mut SharedState));
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeLoadFilterList<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
    rules: JString<'local>,
) -> jboolean {
    let result = (|| -> Result<()> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let rules = read_string(&mut env, &rules)?;
        let mut guard = state.write().map_err(|_| anyhow!("engine lock poisoned"))?;
        let engine = build_engine(&rules, &guard.resources);
        guard.engine = engine;
        Ok(())
    })();

    match result {
        Ok(()) => JNI_TRUE,
        Err(error) => {
            throw_runtime(&mut env, format!("loadFilterList failed: {error:#}"));
            JNI_FALSE
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeLoadResources<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
    resources_json: JString<'local>,
) -> jboolean {
    let result = (|| -> Result<()> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let raw = read_string(&mut env, &resources_json)?;
        let resources: Vec<Resource> = serde_json::from_str(&raw)?;
        let mut guard = state.write().map_err(|_| anyhow!("engine lock poisoned"))?;
        guard.engine.use_resources(resources.clone());
        guard.resources = resources;
        Ok(())
    })();

    match result {
        Ok(()) => JNI_TRUE,
        Err(error) => {
            throw_runtime(&mut env, format!("loadResources failed: {error:#}"));
            JNI_FALSE
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeCheckNetworkRequest<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
    url: JString<'local>,
    source_url: JString<'local>,
    request_type: JString<'local>,
    method: JString<'local>,
) -> jstring {
    let result = (|| -> Result<String> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let url = read_string(&mut env, &url)?;
        let source_url = read_string(&mut env, &source_url)?;
        let request_type = read_string(&mut env, &request_type)?;
        let method = read_string(&mut env, &method)?;

        let request = Request::new(&url, &source_url, &request_type, &method)?;
        let guard = state.read().map_err(|_| anyhow!("engine lock poisoned"))?;
        let decision = guard.engine.check_network_request(&request);
        let payload = json!({
            "blocked": decision.should_block(),
            "important": decision.important,
            "exception": decision.exception.is_some(),
            "rewritten_url": decision.rewritten_url,
        });
        Ok(payload.to_string())
    })();

    match result {
        Ok(json) => env
            .new_string(json)
            .map(|value| value.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(error) => {
            throw_runtime(&mut env, format!("checkNetworkRequest failed: {error:#}"));
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeGetCosmeticResources<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
    url: JString<'local>,
) -> jstring {
    let result = (|| -> Result<String> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let url = read_string(&mut env, &url)?;
        let guard = state.read().map_err(|_| anyhow!("engine lock poisoned"))?;
        let resources = guard.engine.url_cosmetic_resources(&url);
        let payload = json!({
            "hide_selectors": resources.hide_selectors.into_iter().collect::<Vec<_>>(),
            "procedural_actions": resources.procedural_actions.into_iter().collect::<Vec<_>>(),
            "exceptions": resources.exceptions.into_iter().collect::<Vec<_>>(),
            "injected_script": resources.injected_script,
            "generichide": resources.generichide,
        });
        Ok(payload.to_string())
    })();

    match result {
        Ok(json) => env
            .new_string(json)
            .map(|value| value.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(error) => {
            throw_runtime(&mut env, format!("getCosmeticResources failed: {error:#}"));
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeHiddenClassIdSelectors<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
    classes_json: JString<'local>,
    ids_json: JString<'local>,
    exceptions_json: JString<'local>,
) -> jstring {
    let result = (|| -> Result<String> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let classes = parse_string_array(&read_string(&mut env, &classes_json)?)?;
        let ids = parse_string_array(&read_string(&mut env, &ids_json)?)?;
        let exceptions: HashSet<String> =
            parse_string_array(&read_string(&mut env, &exceptions_json)?)?
                .into_iter()
                .collect();
        let guard = state.read().map_err(|_| anyhow!("engine lock poisoned"))?;
        let selectors = guard.engine.hidden_class_id_selectors(classes, ids, &exceptions);
        let payload: Value = json!(selectors);
        Ok(payload.to_string())
    })();

    match result {
        Ok(json) => env
            .new_string(json)
            .map(|value| value.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(error) => {
            throw_runtime(
                &mut env,
                format!("hiddenClassIdSelectors failed: {error:#}"),
            );
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeSerialize<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
) -> jbyteArray {
    let result = (|| -> Result<Vec<u8>> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let guard = state.read().map_err(|_| anyhow!("engine lock poisoned"))?;
        Ok(guard.engine.serialize())
    })();

    match result {
        Ok(bytes) => env
            .byte_array_from_slice(&bytes)
            .map(|array| array.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zapvideostreamer_core_adblock_engine_NativeAdBlockEngine_nativeDeserialize<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    ptr: jlong,
    data: JByteArray<'local>,
) -> jboolean {
    let result = (|| -> Result<()> {
        let state = state_from_ptr(ptr).ok_or_else(|| anyhow!("null engine handle"))?;
        let bytes: Vec<u8> = env.convert_byte_array(&data)?;
        let mut guard = state.write().map_err(|_| anyhow!("engine lock poisoned"))?;
        let mut engine = Engine::default();
        engine.deserialize(&bytes)?;
        engine.use_resources(guard.resources.clone());
        guard.engine = engine;
        Ok(())
    })();

    match result {
        Ok(()) => JNI_TRUE,
        Err(error) => {
            throw_runtime(&mut env, format!("deserialize failed: {error:#}"));
            JNI_FALSE
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    fn resources_fixture() -> Vec<Resource> {
        let raw = include_str!("../../src/main/assets/adblock/resources.json");
        serde_json::from_str(raw).expect("bundled resources parse")
    }

    fn engine_with(rules: &str) -> Engine {
        build_engine(rules, &resources_fixture())
    }

    fn request<'a>(url: &'a str, source: &'a str, kind: &'a str) -> Request {
        Request::new(url, source, kind, "get").expect("valid request")
    }

    #[test]
    fn bundles_valid_resources() {
        let resources = resources_fixture();
        assert!(resources.len() > 100);
        assert!(resources.iter().any(|r| r.name == "noop.js"));
    }

    #[test]
    fn blocks_matching_ad_requests_and_allows_benign() {
        let engine = engine_with("||doubleclick.net^\n||googlesyndication.com^$script");
        assert!(
            engine
                .check_network_request(&request(
                    "https://ad.doubleclick.net/footer.js",
                    "https://example.com/",
                    "script",
                ))
                .should_block()
        );
        assert!(
            !engine
                .check_network_request(&request(
                    "https://example.com/logo.png",
                    "https://example.com/",
                    "image",
                ))
                .should_block()
        );
    }

    #[test]
    fn exception_rules_override_blocks() {
        let engine = engine_with("||ads.example.com^\n@@||ads.example.com/allowed.js$script");
        assert!(
            !engine
                .check_network_request(&request(
                    "https://ads.example.com/allowed.js",
                    "https://site.example/",
                    "script",
                ))
                .should_block()
        );
        assert!(
            engine
                .check_network_request(&request(
                    "https://ads.example.com/blocked.js",
                    "https://site.example/",
                    "script",
                ))
                .should_block()
        );
    }

    #[test]
    fn important_rules_override_exceptions() {
        let engine = engine_with(
            "||ads.example.com^$important\n@@||ads.example.com^$script",
        );
        let result = engine.check_network_request(&request(
            "https://ads.example.com/ad.js",
            "https://site.example/",
            "script",
        ));
        assert!(result.should_block());
        assert!(result.important);
    }

    #[test]
    fn third_party_option_respects_source_domain() {
        let engine = engine_with("||tracker.example^$third-party");
        assert!(
            engine
                .check_network_request(&request(
                    "https://tracker.example/pixel",
                    "https://news.example/",
                    "image",
                ))
                .should_block()
        );
        assert!(
            !engine
                .check_network_request(&request(
                    "https://tracker.example/pixel",
                    "https://tracker.example/",
                    "image",
                ))
                .should_block()
        );
    }

    #[test]
    fn removeparam_returns_rewritten_url() {
        let engine = engine_with("||example.com^$removeparam=utm_source");
        let result = engine.check_network_request(&request(
            "https://example.com/page?utm_source=newsletter&id=5",
            "https://example.com/",
            "document",
        ));
        assert!(!result.should_block());
        assert_eq!(
            result.rewritten_url.as_deref(),
            Some("https://example.com/page?id=5")
        );
    }

    #[test]
    fn cosmetic_specific_and_generic_selectors() {
        let engine = engine_with(
            "example.com##.site-ad\nexample.com#@#.generic-ad\n##.generic-ad\n##.ad-banner",
        );
        let resources = engine.url_cosmetic_resources("https://example.com/page");
        assert!(resources.hide_selectors.contains(".site-ad"));
        assert!(!resources.hide_selectors.contains(".generic-ad"));

        let exceptions: HashSet<String> = resources.exceptions.clone();
        let classes = ["ad-banner", "generic-ad"];
        let ids: [&str; 0] = [];
        let generic = engine.hidden_class_id_selectors(classes, ids, &exceptions);
        assert!(generic.iter().any(|s| s.contains("ad-banner")));
        assert!(!generic.iter().any(|s| s.contains("generic-ad")));
    }

    #[test]
    fn generichide_exception_is_reported() {
        let engine = engine_with("##.ad-banner\n@@||example.com^$generichide");
        let resources = engine.url_cosmetic_resources("https://example.com/page");
        assert!(resources.generichide);
    }

    #[test]
    fn scriptlet_rules_produce_injected_script() {
        let engine = engine_with("example.com##+js(set-constant, foo, true)");
        let resources = engine.url_cosmetic_resources("https://example.com/page");
        assert!(
            !resources.injected_script.is_empty(),
            "expected scriptlet injection for set-constant"
        );
        assert!(resources.injected_script.contains("foo"));
    }

    #[test]
    fn serialize_deserialize_preserves_rules_and_resources() {
        let rules = "||ads.example.com^\nexample.com##.site-ad\nexample.com##+js(set-constant, foo, true)";
        let engine = engine_with(rules);
        let bytes = engine.serialize();

        let mut restored = Engine::default();
        restored.deserialize(&bytes).expect("deserialize");
        restored.use_resources(resources_fixture());

        assert!(
            restored
                .check_network_request(&request(
                    "https://ads.example.com/banner.png",
                    "https://example.com/",
                    "image",
                ))
                .should_block()
        );
        let resources = restored.url_cosmetic_resources("https://example.com/page");
        assert!(resources.hide_selectors.contains(".site-ad"));
        assert!(!resources.injected_script.is_empty());
    }
}
