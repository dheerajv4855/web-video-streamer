use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::env;
use std::fs;

fn main() {
    let args: Vec<String> = env::args().collect();
    if args.len() < 3 {
        eprintln!(
            "usage: adblock_spike <requests.json> <filter-list.txt> [filter-list.txt ...]"
        );
        std::process::exit(2);
    }

    let requests_path = &args[1];
    let list_paths = &args[2..];

    let mut rules = String::new();
    for path in list_paths {
        let text = fs::read_to_string(path).unwrap_or_else(|error| {
            eprintln!("failed to read {path}: {error}");
            std::process::exit(1);
        });
        rules.push_str(&text);
        if !rules.ends_with('\n') {
            rules.push('\n');
        }
    }

    let mut set = FilterSet::new(false);
    set.add_filter_list(rules, ParseOptions::default());
    let engine = Engine::new_with_filter_set(set);

    let raw = fs::read_to_string(requests_path).unwrap_or_else(|error| {
        eprintln!("failed to read {requests_path}: {error}");
        std::process::exit(1);
    });
    let payload: Value = serde_json::from_str(&raw).expect("requests JSON must be valid");
    let sites = payload["sites"].as_array().expect("sites array");

    let mut out_sites = Vec::new();
    let mut total_all = 0u64;
    let mut blocked_all = 0u64;
    let mut category_totals: BTreeMap<String, (u64, u64)> = BTreeMap::new();
    let mut blocked_by_type: BTreeMap<String, u64> = BTreeMap::new();
    let mut parse_errors = 0u64;

    for site in sites {
        let name = site["name"].as_str().unwrap_or("unknown");
        let category = site["category"].as_str().unwrap_or("unknown");
        let site_url = site["url"].as_str().unwrap_or("");
        let requests = site["requests"].as_array().cloned().unwrap_or_default();
        let cosmetic_selector_count = engine
            .url_cosmetic_resources(site_url)
            .hide_selectors
            .len();
        let mut total = 0u64;
        let mut blocked = 0u64;
        let mut site_parse_errors = 0u64;
        let mut top_blocked_hosts: BTreeMap<String, u64> = BTreeMap::new();

        for item in &requests {
            let url = item["url"].as_str().unwrap_or("");
            let source = item["sourceUrl"].as_str().unwrap_or("");
            let request_type = item["requestType"].as_str().unwrap_or("other");
            let method = item["method"].as_str().unwrap_or("GET");
            total += 1;

            let request = match Request::new(url, source, request_type, method) {
                Ok(request) => request,
                Err(_) => {
                    site_parse_errors += 1;
                    parse_errors += 1;
                    continue;
                }
            };
            if engine.check_network_request(&request).should_block() {
                blocked += 1;
                *top_blocked_hosts
                    .entry(host_of(url))
                    .or_insert(0) += 1;
                *blocked_by_type.entry(request_type.to_string()).or_insert(0) += 1;
            }
        }

        total_all += total;
        blocked_all += blocked;
        let entry = category_totals.entry(category.to_string()).or_insert((0, 0));
        entry.0 += total;
        entry.1 += blocked;

        let mut hosts: Vec<(String, u64)> = top_blocked_hosts.into_iter().collect();
        hosts.sort_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(&b.0)));
        hosts.truncate(8);

        out_sites.push(json!({
            "name": name,
            "category": category,
            "totalRequests": total,
            "blockedRequests": blocked,
            "blockRate": rate(blocked, total),
            "cosmeticSelectors": cosmetic_selector_count,
            "parseErrors": site_parse_errors,
            "topBlockedHosts": hosts.iter().map(|(host, count)| json!({"host": host, "count": count})).collect::<Vec<_>>(),
        }));
    }

    let categories: Vec<Value> = category_totals
        .iter()
        .map(|(category, (total, blocked))| {
            json!({
                "category": category,
                "totalRequests": total,
                "blockedRequests": blocked,
                "blockRate": rate(*blocked, *total),
            })
        })
        .collect();

    let result = json!({
        "generatedAt": chrono_now(),
        "requestLog": requests_path,
        "filterLists": list_paths,
        "totalRequests": total_all,
        "blockedRequests": blocked_all,
        "blockRate": rate(blocked_all, total_all),
        "parseErrors": parse_errors,
        "categories": categories,
        "blockedByRequestType": blocked_by_type,
        "sites": out_sites,
    });
    println!("{}", serde_json::to_string_pretty(&result).unwrap());
}

fn rate(blocked: u64, total: u64) -> f64 {
    if total == 0 {
        0.0
    } else {
        (blocked as f64 * 1000.0 / total as f64).round() / 10.0
    }
}

fn host_of(url: &str) -> String {
    url.split("://")
        .nth(1)
        .unwrap_or(url)
        .split('/')
        .next()
        .unwrap_or("")
        .split('@')
        .last()
        .unwrap_or("")
        .split(':')
        .next()
        .unwrap_or("")
        .to_lowercase()
}

fn chrono_now() -> String {
    use std::time::{SystemTime, UNIX_EPOCH};
    let seconds = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_secs())
        .unwrap_or(0);
    seconds.to_string()
}
