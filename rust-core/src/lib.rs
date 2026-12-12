use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::sync::{OnceLock, RwLock};
use walkdir::WalkDir;

#[derive(Serialize)]
struct ScanItem {
    path: String,
    name: String,
    size_bytes: u64,
    category: String, // "apk", "large", "empty_dir", "thumb_cache"
}

#[derive(Serialize)]
struct ScanReport {
    total_scanned_files: u64,
    total_reclaimable_bytes: u64,
    items: Vec<ScanItem>,
}

#[derive(Serialize)]
struct SystemMetrics {
    mem_total_kb: u64,
    mem_available_kb: u64,
    mem_used_kb: u64,
}

#[derive(Deserialize)]
struct DeleteRequest {
    paths: Vec<String>,
}

#[derive(Serialize)]
struct DeleteReport {
    deleted_count: u64,
    freed_bytes: u64,
    failed_count: u64,
}

fn is_safe_user_path(path: &Path) -> bool {
    let s = path.to_string_lossy();
    // Skip Android/data and Android/obb protected folders & hidden system folders
    !s.contains("/Android/data")
        && !s.contains("/Android/obb")
        && !s.contains("/.android_secure")
}

fn scan_storage_internal(root_path: &str, large_threshold_mb: u64) -> ScanReport {
    let threshold_bytes = large_threshold_mb * 1024 * 1024;
    let mut total_scanned: u64 = 0;
    let mut reclaimable: u64 = 0;
    let mut items: Vec<ScanItem> = Vec::new();

    let root = Path::new(root_path);
    if !root.exists() {
        return ScanReport {
            total_scanned_files: 0,
            total_reclaimable_bytes: 0,
            items,
        };
    }

    for entry in WalkDir::new(root)
        .follow_links(false)
        .into_iter()
        .filter_entry(|e| is_safe_user_path(e.path()))
        .flatten()
    {
        let path = entry.path();
        if path == root {
            continue;
        }

        if entry.file_type().is_dir() {
            if let Ok(mut rd) = fs::read_dir(path) {
                if rd.next().is_none() {
                    items.push(ScanItem {
                        path: path.to_string_lossy().to_string(),
                        name: entry.file_name().to_string_lossy().to_string(),
                        size_bytes: 0,
                        category: "empty_dir".to_string(),
                    });
                }
            }
            continue;
        }

        if !entry.file_type().is_file() {
            continue;
        }

        total_scanned += 1;
        let size = entry.metadata().map(|m| m.len()).unwrap_or(0);
        let name = entry.file_name().to_string_lossy().to_string();
        let lower = name.to_lowercase();
        let path_str = path.to_string_lossy().to_string();

        let category = if lower.ends_with(".apk") || lower.ends_with(".apks") || lower.ends_with(".xapk") {
            Some("apk")
        } else if path_str.contains("/.thumbnails/") || lower.ends_with(".tmp") || lower.ends_with(".log") {
            Some("thumb_cache")
        } else if size >= threshold_bytes {
            Some("large")
        } else {
            None
        };

        if let Some(cat) = category {
            reclaimable += size;
            items.push(ScanItem {
                path: path_str,
                name,
                size_bytes: size,
                category: cat.to_string(),
            });
        }
    }

    // Sort largest items first for clean UI presentation
    items.sort_by(|a, b| b.size_bytes.cmp(&a.size_bytes));
    // Cap to 250 items so JNI JSON transfer stays instant
    if items.len() > 250 {
        items.truncate(250);
    }

    ScanReport {
        total_scanned_files: total_scanned,
        total_reclaimable_bytes: reclaimable,
        items,
    }
}

fn read_meminfo() -> SystemMetrics {
    let content = fs::read_to_string("/proc/meminfo").unwrap_or_default();
    let mut total_kb: u64 = 0;
    let mut avail_kb: u64 = 0;

    for line in content.lines() {
        if let Some(rest) = line.strip_prefix("MemTotal:") {
            total_kb = rest
                .split_whitespace()
                .next()
                .and_then(|v| v.parse::<u64>().ok())
                .unwrap_or(0);
        } else if let Some(rest) = line.strip_prefix("MemAvailable:") {
            avail_kb = rest
                .split_whitespace()
                .next()
                .and_then(|v| v.parse::<u64>().ok())
                .unwrap_or(0);
        }
    }

    SystemMetrics {
        mem_total_kb: total_kb,
        mem_available_kb: avail_kb,
        mem_used_kb: total_kb.saturating_sub(avail_kb),
    }
}

fn delete_paths_internal(paths: &[String]) -> DeleteReport {
    let mut deleted: u64 = 0;
    let mut freed: u64 = 0;
    let mut failed: u64 = 0;

    for p in paths {
        let path = Path::new(p);
        if !path.exists() {
            continue;
        }
        if path.is_dir() {
            match fs::remove_dir(path) {
                Ok(_) => deleted += 1,
                Err(_) => failed += 1,
            }
        } else {
            let size = fs::metadata(path).map(|m| m.len()).unwrap_or(0);
            match fs::remove_file(path) {
                Ok(_) => {
                    deleted += 1;
                    freed += size;
                }
                Err(_) => failed += 1,
            }
        }
    }

    DeleteReport {
        deleted_count: deleted,
        freed_bytes: freed,
        failed_count: failed,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_scanStorage(
    mut env: JNIEnv,
    _class: JClass,
    root_path: JString,
    large_threshold_mb: jni::sys::jlong,
) -> jstring {
    let root: String = env
        .get_string(&root_path)
        .map(|s| s.into())
        .unwrap_or_else(|_| "/storage/emulated/0".to_string());

    let threshold = if large_threshold_mb > 0 {
        large_threshold_mb as u64
    } else {
        50
    };

    let report = scan_storage_internal(&root, threshold);
    let json = serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_deleteFiles(
    mut env: JNIEnv,
    _class: JClass,
    paths_json: JString,
) -> jstring {
    let raw: String = env
        .get_string(&paths_json)
        .map(|s| s.into())
        .unwrap_or_else(|_| "{\"paths\":[]}".to_string());

    let req: DeleteRequest =
        serde_json::from_str(&raw).unwrap_or(DeleteRequest { paths: Vec::new() });
    let report = delete_paths_internal(&req.paths);
    let json = serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_getSystemMetrics(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let metrics = read_meminfo();
    let json = serde_json::to_string(&metrics).unwrap_or_else(|_| "{}".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

const BLOCKED_SUFFIXES: &[&str] = &[
    // Xiaomi / MIUI / HyperOS Ads & Telemetry
    "ad.xiaomi.com",
    "api.ad.xiaomi.com",
    "sdkconfig.ad.xiaomi.com",
    "ad.intl.xiaomi.com",
    "api.ad.intl.xiaomi.com",
    "sdkconfig.ad.intl.xiaomi.com",
    "globalapi.ad.xiaomi.com",
    "new.api.ad.xiaomi.com",
    "test.ad.xiaomi.com",
    "zeus.ad.xiaomi.com",
    "data.mistat.xiaomi.com",
    "data.mistat.intl.xiaomi.com",
    "data.mistat.rus.xiaomi.com",
    "tracking.miui.com",
    "tracking.intl.miui.com",
    "sa.api.intl.miui.com",
    "metok.sys.miui.com",
    "resolver.msg.xiaomi.net",
    "adv.sec.miui.com",
    "adv.sec.intl.miui.com",
    "api.hybrid.xiaomi.com",
    "logupdate.avlyun.sec.miui.com",
    "mazu.sec.miui.com",
    "a0.app.xiaomi.com",
    "feedback.miui.com",
    "ccc.sys.miui.com",
    "abtest.mistat.xiaomi.com",
    "abtest.mistat.intl.xiaomi.com",
    // Google Ads & Measurement
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "adservice.google.com",
    "pagead2.googlesyndication.com",
    "tpc.googlesyndication.com",
    "app-measurement.com",
    "firebase-settings.crashlytics.com",
    // Major Mobile Ad Networks & Mediation
    "ads.mopub.com",
    "unityads.unity3d.com",
    "ads.unity3d.com",
    "applovin.com",
    "applvn.com",
    "vungle.com",
    "chartboost.com",
    "inmobi.com",
    "inmobi.cn",
    "taboola.com",
    "outbrain.com",
    "criteo.com",
    "criteo.net",
    "an.facebook.com",
    "ads.yahoo.com",
    "adcolony.com",
    "ironsrc.com",
    "is.com",
    "pangle.io",
    "pangleglobal.com",
    "byteoversea.com",
    "mintegral.com",
    "rayjump.com",
    "startappservice.com",
    "startappexchange.com",
    "smaato.net",
    "pubmatic.com",
    "rubiconproject.com",
    "openx.net",
    "adnxs.com",
    "casalemedia.com",
    "lijit.com",
    "sharethrough.com",
    "3lift.com",
    "smartadserver.com",
    "tapjoy.com",
    "fyber.com",
    "inner-active.mobi",
    "kidoz.net",
    "supersonicads.com",
    "youappi.com",
    "liftoff.io",
    "bidswitch.net",
    "media.net",
    "amazon-adsystem.com",
    // Attribution & Analytics Trackers
    "adjust.com",
    "adjust.io",
    "appsflyer.com",
    "appsflyersdk.com",
    "branch.io",
    "kochava.com",
    "singular.net",
    "tenjin.com",
    "mixpanel.com",
    "amplitude.com",
    "flurry.com",
    "scorecardresearch.com",
    "quantserve.com",
    "moatads.com",
    "doubleverify.com",
    "adsafeprotected.com",
    "omtrdc.net",
    "demdex.net",
    "krxd.net",
    "bluekai.com",
    "exelator.com",
    "rlcdn.com",
    "tapad.com",
    "mathtag.com",
];

#[derive(Default)]
struct CustomRules {
    whitelist: HashSet<String>,
    blocklist: HashSet<String>,
}

static CUSTOM_RULES: OnceLock<RwLock<CustomRules>> = OnceLock::new();

fn rules_store() -> &'static RwLock<CustomRules> {
    CUSTOM_RULES.get_or_init(|| RwLock::new(CustomRules::default()))
}

fn domain_matches_suffix(clean_domain: &str, suffix: &str) -> bool {
    clean_domain == suffix || clean_domain.ends_with(&format!(".{suffix}"))
}

fn matches_blocklist(domain: &str) -> bool {
    let clean = domain.trim().trim_end_matches('.').to_lowercase();
    if clean.is_empty() {
        return false;
    }

    if let Ok(guard) = rules_store().read() {
        if guard
            .whitelist
            .iter()
            .any(|w| domain_matches_suffix(&clean, w))
        {
            return false;
        }
        if guard
            .blocklist
            .iter()
            .any(|b| domain_matches_suffix(&clean, b))
        {
            return true;
        }
    }

    BLOCKED_SUFFIXES
        .iter()
        .any(|suffix| domain_matches_suffix(&clean, suffix))
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_setCustomRules(
    mut env: JNIEnv,
    _class: JClass,
    whitelist_json: JString,
    blocklist_json: JString,
) {
    let wl_raw: String = env
        .get_string(&whitelist_json)
        .map(|s| s.into())
        .unwrap_or_else(|_| "[]".to_string());
    let bl_raw: String = env
        .get_string(&blocklist_json)
        .map(|s| s.into())
        .unwrap_or_else(|_| "[]".to_string());

    let wl_vec: Vec<String> = serde_json::from_str(&wl_raw).unwrap_or_default();
    let bl_vec: Vec<String> = serde_json::from_str(&bl_raw).unwrap_or_default();

    if let Ok(mut guard) = rules_store().write() {
        guard.whitelist = wl_vec
            .into_iter()
            .map(|s| s.trim().trim_end_matches('.').to_lowercase())
            .filter(|s| !s.is_empty())
            .collect();
        guard.blocklist = bl_vec
            .into_iter()
            .map(|s| s.trim().trim_end_matches('.').to_lowercase())
            .filter(|s| !s.is_empty())
            .collect();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_shouldBlockDomain(
    mut env: JNIEnv,
    _class: JClass,
    domain: JString,
) -> jni::sys::jboolean {
    let d: String = env
        .get_string(&domain)
        .map(|s| s.into())
        .unwrap_or_default();
    if matches_blocklist(&d) {
        1
    } else {
        0
    }
}

fn generate_hosts_blocklist_internal() -> String {
    let (whitelist, custom_blocklist) = if let Ok(guard) = rules_store().read() {
        (guard.whitelist.clone(), guard.blocklist.clone())
    } else {
        (HashSet::new(), HashSet::new())
    };

    let mut domains = std::collections::BTreeSet::new();
    for &d in BLOCKED_SUFFIXES {
        let clean = d.trim().trim_end_matches('.').to_lowercase();
        if !clean.is_empty() && !clean.contains(char::is_whitespace) {
            domains.insert(clean);
        }
    }
    for d in custom_blocklist {
        let clean = d.trim().trim_end_matches('.').to_lowercase();
        if !clean.is_empty() && !clean.contains(char::is_whitespace) {
            domains.insert(clean);
        }
    }

    let mut out = String::from("127.0.0.1 localhost\n::1 ip6-localhost\n# Oxied Systemless Hosts\n");
    for d in domains {
        if whitelist.iter().any(|w| domain_matches_suffix(&d, w)) {
            continue;
        }
        out.push_str("0.0.0.0 ");
        out.push_str(&d);
        out.push('\n');
    }
    out
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_generateHostsBlocklist(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let hosts = generate_hosts_blocklist_internal();
    env.new_string(hosts)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[derive(Serialize)]
struct DuplicateFile {
    path: String,
    name: String,
}

#[derive(Serialize)]
struct DuplicateGroup {
    hash: String,
    size_bytes: u64,
    files: Vec<DuplicateFile>,
}

#[derive(Serialize)]
struct DuplicateReport {
    total_groups: usize,
    total_wasted_bytes: u64,
    groups: Vec<DuplicateGroup>,
}

fn partial_hash(path: &Path, size: u64) -> Option<[u8; 32]> {
    let mut file = fs::File::open(path).ok()?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 16 * 1024];

    let n = file.read(&mut buf).ok()?;
    hasher.update(&buf[..n]);

    if size > 32 * 1024 {
        file.seek(SeekFrom::End(-(16 * 1024))).ok()?;
        let n2 = file.read(&mut buf).ok()?;
        hasher.update(&buf[..n2]);
    }
    Some(hasher.finalize().into())
}

fn full_hash(path: &Path) -> Option<String> {
    let mut file = fs::File::open(path).ok()?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf).ok()?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let digest = hasher.finalize();
    Some(digest.iter().map(|b| format!("{b:02x}")).collect())
}

fn find_duplicates_internal(root_path: &str, min_size_kb: u64) -> DuplicateReport {
    let min_bytes = min_size_kb.max(1) * 1024;
    let mut by_size: HashMap<u64, Vec<PathBuf>> = HashMap::new();

    let root = Path::new(root_path);
    if root.exists() {
        for entry in WalkDir::new(root)
            .follow_links(false)
            .into_iter()
            .filter_entry(|e| is_safe_user_path(e.path()))
            .flatten()
        {
            if !entry.file_type().is_file() {
                continue;
            }
            if let Ok(meta) = entry.metadata() {
                let sz = meta.len();
                if sz >= min_bytes {
                    by_size.entry(sz).or_default().push(entry.path().to_path_buf());
                }
            }
        }
    }

    let mut groups: Vec<DuplicateGroup> = Vec::new();
    let mut wasted: u64 = 0;

    for (size, paths) in by_size {
        if paths.len() < 2 {
            continue;
        }
        let mut by_partial: HashMap<[u8; 32], Vec<PathBuf>> = HashMap::new();
        for p in paths {
            if let Some(ph) = partial_hash(&p, size) {
                by_partial.entry(ph).or_default().push(p);
            }
        }

        for (_ph, candidates) in by_partial {
            if candidates.len() < 2 {
                continue;
            }
            let mut by_full: HashMap<String, Vec<PathBuf>> = HashMap::new();
            for p in candidates {
                if let Some(fh) = full_hash(&p) {
                    by_full.entry(fh).or_default().push(p);
                }
            }
            for (hash, dup_paths) in by_full {
                if dup_paths.len() < 2 {
                    continue;
                }
                wasted += size * ((dup_paths.len() as u64) - 1);
                let files = dup_paths
                    .into_iter()
                    .map(|p| DuplicateFile {
                        name: p
                            .file_name()
                            .map(|n| n.to_string_lossy().to_string())
                            .unwrap_or_default(),
                        path: p.to_string_lossy().to_string(),
                    })
                    .collect();
                groups.push(DuplicateGroup {
                    hash,
                    size_bytes: size,
                    files,
                });
            }
        }
    }

    groups.sort_by(|a, b| b.size_bytes.cmp(&a.size_bytes));
    if groups.len() > 80 {
        groups.truncate(80);
    }

    DuplicateReport {
        total_groups: groups.len(),
        total_wasted_bytes: wasted,
        groups,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_findDuplicates(
    mut env: JNIEnv,
    _class: JClass,
    root_path: JString,
    min_size_kb: jni::sys::jlong,
) -> jstring {
    let root: String = env
        .get_string(&root_path)
        .map(|s| s.into())
        .unwrap_or_else(|_| "/storage/emulated/0".to_string());
    let min_kb = if min_size_kb > 0 { min_size_kb as u64 } else { 100 };
    let report = find_duplicates_internal(&root, min_kb);
    let json = serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn scan_social_media_internal(root_path: &str) -> ScanReport {
    let candidates = [
        format!("{root_path}/WhatsApp/Media"),
        format!("{root_path}/Android/media/com.whatsapp/WhatsApp/Media"),
        format!("{root_path}/WhatsApp Business/Media"),
        format!("{root_path}/Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
        format!("{root_path}/Telegram"),
    ];

    let mut total_scanned: u64 = 0;
    let mut reclaimable: u64 = 0;
    let mut items: Vec<ScanItem> = Vec::new();

    for base in &candidates {
        let base_path = Path::new(base);
        if !base_path.exists() {
            continue;
        }
        for entry in WalkDir::new(base_path).follow_links(false).into_iter().flatten() {
            if !entry.file_type().is_file() {
                continue;
            }
            let name = entry.file_name().to_string_lossy().to_string();
            if name == ".nomedia" {
                continue;
            }
            total_scanned += 1;
            let size = entry.metadata().map(|m| m.len()).unwrap_or(0);
            if size < 10 * 1024 {
                continue;
            }
            let path_str = entry.path().to_string_lossy().to_string();
            let cat = if path_str.contains("/Sent") || path_str.contains("/.Statuses") {
                "wa_sent"
            } else if path_str.contains("Video") {
                "wa_video"
            } else if path_str.contains("Images") {
                "wa_image"
            } else if path_str.contains("Voice") || path_str.contains("Audio") {
                "wa_audio"
            } else {
                "wa_doc"
            };
            reclaimable += size;
            items.push(ScanItem {
                path: path_str,
                name,
                size_bytes: size,
                category: cat.to_string(),
            });
        }
    }

    items.sort_by(|a, b| b.size_bytes.cmp(&a.size_bytes));
    if items.len() > 250 {
        items.truncate(250);
    }

    ScanReport {
        total_scanned_files: total_scanned,
        total_reclaimable_bytes: reclaimable,
        items,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_scanSocialMedia(
    mut env: JNIEnv,
    _class: JClass,
    root_path: JString,
) -> jstring {
    let root: String = env
        .get_string(&root_path)
        .map(|s| s.into())
        .unwrap_or_else(|_| "/storage/emulated/0".to_string());
    let report = scan_social_media_internal(&root);
    let json = serde_json::to_string(&report).unwrap_or_else(|_| "{}".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

const CRITICAL_MIUI_PACKAGES: &[&str] = &[
    "android",
    "com.android.systemui",
    "com.android.settings",
    "com.android.phone",
    "com.android.providers.settings",
    "com.android.providers.telephony",
    "com.miui.securitycenter",
    "com.miui.powerkeeper",
    "com.miui.home",
    "com.xiaomi.finddevice",
    "com.miui.rom",
    "com.lbe.security.miui",
    "com.google.android.gms",
    "com.google.android.gsf",
    "moe.shizuku.privileged.api",
    "com.oxied.app",
    "com.google.android.packageinstaller",
    "com.miui.packageinstaller",
    "com.xiaomi.account",
    "com.miui.system",
    "com.miui.core",
    "com.android.vending",
];

fn is_valid_package_name(pkg: &str) -> bool {
    (3..=128).contains(&pkg.len())
        && pkg.contains('.')
        && pkg
            .split('.')
            .all(|seg| !seg.is_empty() && seg.chars().all(|c| c.is_ascii_alphanumeric() || c == '_'))
}

#[derive(Serialize)]
struct ShizukuCmdPlan {
    allowed: bool,
    args: Vec<String>,
    reason: String,
}

fn validate_shizuku_command_internal(action: &str, target: &str) -> ShizukuCmdPlan {
    let target_clean = target.trim();
    let is_critical = CRITICAL_MIUI_PACKAGES
        .iter()
        .any(|&p| p.eq_ignore_ascii_case(target_clean));

    match action.trim() {
        "ping_id" => ShizukuCmdPlan {
            allowed: true,
            args: vec!["id".to_string()],
            reason: "OK".to_string(),
        },
        "trim_caches" => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "pm".to_string(),
                "trim-caches".to_string(),
                "999999999999".to_string(),
            ],
            reason: "OK".to_string(),
        },
        "cmd_trim_caches" => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "cmd".to_string(),
                "package".to_string(),
                "trim-caches".to_string(),
                "999999999999".to_string(),
            ],
            reason: "OK".to_string(),
        },
        "force_stop" if is_valid_package_name(target_clean) && !is_critical => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "am".to_string(),
                "force-stop".to_string(),
                target_clean.to_string(),
            ],
            reason: "OK".to_string(),
        },
        "disable_pkg" if is_valid_package_name(target_clean) && !is_critical => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "pm".to_string(),
                "disable-user".to_string(),
                "--user".to_string(),
                "0".to_string(),
                target_clean.to_string(),
            ],
            reason: "OK".to_string(),
        },
        "enable_pkg" if is_valid_package_name(target_clean) => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "pm".to_string(),
                "enable".to_string(),
                target_clean.to_string(),
            ],
            reason: "OK".to_string(),
        },
        "perf_mode_on" => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "cmd".to_string(),
                "power".to_string(),
                "set-fixed-performance-mode-enabled".to_string(),
                "true".to_string(),
            ],
            reason: "OK".to_string(),
        },
        "perf_mode_off" => ShizukuCmdPlan {
            allowed: true,
            args: vec![
                "cmd".to_string(),
                "power".to_string(),
                "set-fixed-performance-mode-enabled".to_string(),
                "false".to_string(),
            ],
            reason: "OK".to_string(),
        },
        _ => ShizukuCmdPlan {
            allowed: false,
            args: Vec::new(),
            reason: "Unsupported or protected target".to_string(),
        },
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_validateShizukuCommand(
    mut env: JNIEnv,
    _class: JClass,
    action: JString,
    target: JString,
) -> jstring {
    let action_str: String = env
        .get_string(&action)
        .map(|s| s.into())
        .unwrap_or_default();
    let target_str: String = env
        .get_string(&target)
        .map(|s| s.into())
        .unwrap_or_default();

    let plan = validate_shizuku_command_internal(&action_str, &target_str);
    let json = serde_json::to_string(&plan).unwrap_or_else(|_| {
        "{\"allowed\":false,\"args\":[],\"reason\":\"Serialization error\"}".to_string()
    });
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn is_safe_token(s: &str) -> bool {
    (2..=32).contains(&s.len())
        && s.chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
}

#[derive(Serialize)]
struct KernelCmdPlan {
    allowed: bool,
    script: String,
    reason: String,
}

fn kernel_allowed(script: impl Into<String>) -> KernelCmdPlan {
    KernelCmdPlan {
        allowed: true,
        script: script.into(),
        reason: "OK".to_string(),
    }
}

fn kernel_rejected() -> KernelCmdPlan {
    KernelCmdPlan {
        allowed: false,
        script: String::new(),
        reason: "Invalid or unsafe kernel parameter".to_string(),
    }
}

fn parse_firewall_entries(raw: &str) -> Option<Vec<(u32, u8)>> {
    if raw.is_empty() {
        return Some(Vec::new());
    }
    let mut rules = Vec::new();
    for entry in raw.split(',') {
        let trimmed = entry.trim();
        let (uid_str, mode_str) = trimmed.split_once(':')?;
        let uid = uid_str.parse::<u32>().ok()?;
        if !(10_000..=99_999).contains(&uid) {
            return None;
        }
        let mode = mode_str.parse::<u8>().ok()?;
        if !(1..=3).contains(&mode) {
            return None;
        }
        rules.push((uid, mode));
    }
    Some(rules)
}

fn build_firewall_sync_script(rules: &[(u32, u8)]) -> String {
    let mut lines = vec![
        "iptables -N OXIED_FW 2>/dev/null || true".to_string(),
        "iptables -F OXIED_FW".to_string(),
        "iptables -C OUTPUT -j OXIED_FW 2>/dev/null || iptables -I OUTPUT 1 -j OXIED_FW"
            .to_string(),
        "ip6tables -N OXIED_FW 2>/dev/null || true".to_string(),
        "ip6tables -F OXIED_FW".to_string(),
        "ip6tables -C OUTPUT -j OXIED_FW 2>/dev/null || ip6tables -I OUTPUT 1 -j OXIED_FW"
            .to_string(),
    ];

    for &(uid, mode) in rules {
        match mode {
            1 => {
                lines.push(format!(
                    "iptables -A OXIED_FW -o wlan+ -m owner --uid-owner {uid} -j REJECT"
                ));
                lines.push(format!(
                    "ip6tables -A OXIED_FW -o wlan+ -m owner --uid-owner {uid} -j REJECT"
                ));
            }
            2 => {
                lines.push(format!(
                    "iptables -A OXIED_FW -o rmnet+ -m owner --uid-owner {uid} -j REJECT"
                ));
                lines.push(format!(
                    "iptables -A OXIED_FW -o ccmni+ -m owner --uid-owner {uid} -j REJECT"
                ));
                lines.push(format!(
                    "ip6tables -A OXIED_FW -o rmnet+ -m owner --uid-owner {uid} -j REJECT"
                ));
                lines.push(format!(
                    "ip6tables -A OXIED_FW -o ccmni+ -m owner --uid-owner {uid} -j REJECT"
                ));
            }
            3 => {
                lines.push(format!(
                    "iptables -A OXIED_FW ! -o lo -m owner --uid-owner {uid} -j REJECT"
                ));
                lines.push(format!(
                    "ip6tables -A OXIED_FW ! -o lo -m owner --uid-owner {uid} -j REJECT"
                ));
            }
            _ => {}
        }
    }

    lines.join("\n")
}

fn build_kernel_command_internal(action: &str, param1: &str, param2: &str) -> KernelCmdPlan {
    let act = action.trim();
    let p1 = param1.trim();
    let p2 = param2.trim();

    match act {
        "check_root" => kernel_allowed("id"),
        "read_kernel_snapshot" => kernel_allowed(
            concat!(
                "P0=/sys/devices/system/cpu/cpufreq/policy0; [ -d \"$P0\" ] || P0=/sys/devices/system/cpu/cpu0/cpufreq\n",
                "P4=/sys/devices/system/cpu/cpufreq/policy4; [ -d \"$P4\" ] || P4=/sys/devices/system/cpu/cpu4/cpufreq\n",
                "G=/sys/class/kgsl/kgsl-3d0/devfreq\n",
                "Q=/sys/block/sda/queue; [ -e \"$Q/scheduler\" ] || Q=/sys/block/mmcblk0/queue\n",
                "echo \"KERNEL=$(uname -r)\"\n",
                "echo \"CPU0_GOV=$(cat \"$P0/scaling_governor\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU0_CUR=$(cat \"$P0/scaling_cur_freq\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU0_MAX=$(cat \"$P0/scaling_max_freq\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU0_AVAIL=$(cat \"$P0/scaling_available_governors\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU4_GOV=$(cat \"$P4/scaling_governor\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU4_CUR=$(cat \"$P4/scaling_cur_freq\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU4_MAX=$(cat \"$P4/scaling_max_freq\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"CPU4_AVAIL=$(cat \"$P4/scaling_available_governors\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"GPU_GOV=$(cat \"$G/governor\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"GPU_CUR=$(cat \"$G/cur_freq\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"GPU_AVAIL=$(cat \"$G/available_governors\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"SWAPPINESS=$(cat /proc/sys/vm/swappiness 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"ZRAM_BYTES=$(cat /sys/block/zram0/disksize 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"IO_SCHED=$(cat \"$Q/scheduler\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"IO_READAHEAD=$(cat \"$Q/read_ahead_kb\" 2>/dev/null | tr '\\n' ' ')\"\n",
                "if [ -f /data/adb/modules/oxied_hosts/system/etc/hosts ] && [ ! -e /data/adb/modules/oxied_hosts/disable ]; then echo \"HOSTS_ACTIVE=1\"; else echo \"HOSTS_ACTIVE=0\"; fi\n",
                "TCPU=\"\"; TGPU=\"\"; TBAT=\"\"; TSKIN=\"\"\n",
                "for Z in /sys/class/thermal/thermal_zone*; do\n",
                "  [ -r \"$Z/type\" ] && [ -r \"$Z/temp\" ] || continue\n",
                "  ZT=$(cat \"$Z/type\" 2>/dev/null | tr 'A-Z' 'a-z' | tr -d ' \\t\\r\\n')\n",
                "  case \"$ZT\" in\n",
                "    cpu*|cpuss*) [ -z \"$TCPU\" ] && TCPU=$(cat \"$Z/temp\" 2>/dev/null | tr -d ' \\t\\r\\n') ;;\n",
                "    gpu*|gpuss*) [ -z \"$TGPU\" ] && TGPU=$(cat \"$Z/temp\" 2>/dev/null | tr -d ' \\t\\r\\n') ;;\n",
                "    battery) [ -z \"$TBAT\" ] && TBAT=$(cat \"$Z/temp\" 2>/dev/null | tr -d ' \\t\\r\\n') ;;\n",
                "    xo-therm*|skin*|quiet-therm*) [ -z \"$TSKIN\" ] && TSKIN=$(cat \"$Z/temp\" 2>/dev/null | tr -d ' \\t\\r\\n') ;;\n",
                "  esac\n",
                "done\n",
                "echo \"THERM_CPU=$TCPU\"\n",
                "echo \"THERM_GPU=$TGPU\"\n",
                "echo \"THERM_BAT=$TBAT\"\n",
                "echo \"THERM_SKIN=$TSKIN\"\n",
                "B=/sys/class/power_supply/battery; CHG_SUP=0; CHG_SUS=-1\n",
                "if [ -w \"$B/input_suspend\" ]; then\n",
                "  CHG_SUP=1; V=$(cat \"$B/input_suspend\" 2>/dev/null | tr -d ' \\t\\r\\n')\n",
                "  if [ \"$V\" = \"1\" ]; then CHG_SUS=1; else CHG_SUS=0; fi\n",
                "elif [ -w \"$B/battery_charging_enabled\" ]; then\n",
                "  CHG_SUP=1; V=$(cat \"$B/battery_charging_enabled\" 2>/dev/null | tr -d ' \\t\\r\\n')\n",
                "  if [ \"$V\" = \"0\" ]; then CHG_SUS=1; else CHG_SUS=0; fi\n",
                "elif [ -w \"$B/charging_enabled\" ]; then\n",
                "  CHG_SUP=1; V=$(cat \"$B/charging_enabled\" 2>/dev/null | tr -d ' \\t\\r\\n')\n",
                "  if [ \"$V\" = \"0\" ]; then CHG_SUS=1; else CHG_SUS=0; fi\n",
                "fi\n",
                "echo \"CHG_SUSPENDED=$CHG_SUS\"\n",
                "echo \"CHG_NODE_SUPPORTED=$CHG_SUP\"\n",
                "echo \"ZRAM_COMP=$(cat /sys/block/zram0/comp_algorithm 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"VFS_PRESSURE=$(cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"DIRTY_RATIO=$(cat /proc/sys/vm/dirty_ratio 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"PHANTOM_MAX=$(device_config get activity_manager max_phantom_processes 2>/dev/null | tr -d ' \\t\\r\\n')\"\n",
                "echo \"TCP_CONG=$(cat /proc/sys/net/ipv4/tcp_congestion_control 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"TCP_AVAIL=$(cat /proc/sys/net/ipv4/tcp_available_congestion_control 2>/dev/null | tr '\\n' ' ')\"\n",
                "echo \"TCP_FASTOPEN=$(cat /proc/sys/net/ipv4/tcp_fastopen 2>/dev/null | tr '\\n' ' ')\"\n",
                "if dumpsys package com.miui.powerkeeper 2>/dev/null | grep -q \"^ *com\\.miui\\.powerkeeper\\.PowerKeeperBackgroundService$\"; then echo \"PK_TAMED=1\"; else echo \"PK_TAMED=0\"; fi\n",
                "ASCALE=$(settings get global animator_duration_scale 2>/dev/null | tr -d ' \\t\\r\\n'); case \"$ASCALE\" in \"\"|null) ASCALE=\"1.0\" ;; esac; echo \"ANIM_SCALE=$ASCALE\"\n",
                "MRATE=$(settings get system miui_home_animation_rate 2>/dev/null | tr -d ' \\t\\r\\n'); case \"$MRATE\" in \"\"|null) MRATE=\"1\" ;; esac; echo \"MIUI_ANIM_RATE=$MRATE\"\n",
                "IOS=$(cat \"$Q/iostats\" 2>/dev/null | tr -d ' \\t\\r\\n'); if [ \"$IOS\" = \"0\" ]; then echo \"IOSTATS_OFF=1\"; else echo \"IOSTATS_OFF=0\"; fi"
            ),
        ),
        "apply_profile" => match p1 {
            "powersave" => kernel_allowed(concat!(
                "for P in /sys/devices/system/cpu/cpufreq/policy0 /sys/devices/system/cpu/cpu0/cpufreq; do [ -d \"$P\" ] && { if grep -qw powersave \"$P/scaling_available_governors\"; then echo powersave > \"$P/scaling_governor\"; elif grep -qw schedutil \"$P/scaling_available_governors\"; then echo schedutil > \"$P/scaling_governor\"; fi; break; }; done\n",
                "for P in /sys/devices/system/cpu/cpufreq/policy4 /sys/devices/system/cpu/cpu4/cpufreq; do [ -d \"$P\" ] && { if grep -qw powersave \"$P/scaling_available_governors\"; then echo powersave > \"$P/scaling_governor\"; elif grep -qw schedutil \"$P/scaling_available_governors\"; then echo schedutil > \"$P/scaling_governor\"; fi; break; }; done\n",
                "echo 100 > /proc/sys/vm/swappiness"
            )),
            "balanced" => kernel_allowed(concat!(
                "for P in /sys/devices/system/cpu/cpufreq/policy0 /sys/devices/system/cpu/cpu0/cpufreq; do [ -d \"$P\" ] && { grep -qw schedutil \"$P/scaling_available_governors\" && echo schedutil > \"$P/scaling_governor\"; break; }; done\n",
                "for P in /sys/devices/system/cpu/cpufreq/policy4 /sys/devices/system/cpu/cpu4/cpufreq; do [ -d \"$P\" ] && { grep -qw schedutil \"$P/scaling_available_governors\" && echo schedutil > \"$P/scaling_governor\"; break; }; done\n",
                "G=/sys/class/kgsl/kgsl-3d0/devfreq; [ -d \"$G\" ] && grep -qw msm-adreno-tz \"$G/available_governors\" && echo msm-adreno-tz > \"$G/governor\"\n",
                "echo 60 > /proc/sys/vm/swappiness"
            )),
            "performance" => kernel_allowed(concat!(
                "for P in /sys/devices/system/cpu/cpufreq/policy0 /sys/devices/system/cpu/cpu0/cpufreq; do [ -d \"$P\" ] && { grep -qw performance \"$P/scaling_available_governors\" && echo performance > \"$P/scaling_governor\"; break; }; done\n",
                "for P in /sys/devices/system/cpu/cpufreq/policy4 /sys/devices/system/cpu/cpu4/cpufreq; do [ -d \"$P\" ] && { grep -qw performance \"$P/scaling_available_governors\" && echo performance > \"$P/scaling_governor\"; break; }; done\n",
                "G=/sys/class/kgsl/kgsl-3d0/devfreq; if [ -d \"$G\" ]; then if grep -qw performance \"$G/available_governors\"; then echo performance > \"$G/governor\"; elif grep -qw msm-adreno-tz \"$G/available_governors\"; then echo msm-adreno-tz > \"$G/governor\"; fi; fi\n",
                "sync; echo 1 > /proc/sys/vm/drop_caches"
            )),
            _ => kernel_rejected(),
        },
        "set_cpu_governor" if (p1 == "0" || p1 == "4") && is_safe_token(p2) => kernel_allowed(format!(
            "P=/sys/devices/system/cpu/cpufreq/policy{p1}; [ -d \"$P\" ] || P=/sys/devices/system/cpu/cpu{p1}/cpufreq; grep -qw \"{p2}\" \"$P/scaling_available_governors\" && echo \"{p2}\" > \"$P/scaling_governor\""
        )),
        "set_gpu_governor" if is_safe_token(p1) => kernel_allowed(format!(
            "grep -qw \"{p1}\" /sys/class/kgsl/kgsl-3d0/devfreq/available_governors && echo \"{p1}\" > /sys/class/kgsl/kgsl-3d0/devfreq/governor"
        )),
        "drop_caches" if p1 == "1" || p1 == "3" => {
            kernel_allowed(format!("sync && echo {p1} > /proc/sys/vm/drop_caches"))
        }
        "set_swappiness" => match p1.parse::<u32>() {
            Ok(val) if (10..=160).contains(&val) => {
                kernel_allowed(format!("echo {val} > /proc/sys/vm/swappiness"))
            }
            _ => kernel_rejected(),
        },
        "set_io_scheduler" if is_safe_token(p1) => match p2.parse::<u32>() {
            Ok(ra) if matches!(ra, 128 | 256 | 512 | 1024) => kernel_allowed(format!(
                "Q=/sys/block/sda/queue; [ -e \"$Q/scheduler\" ] || Q=/sys/block/mmcblk0/queue; grep -qw \"{p1}\" \"$Q/scheduler\" && echo \"{p1}\" > \"$Q/scheduler\" && echo {ra} > \"$Q/read_ahead_kb\""
            )),
            _ => kernel_rejected(),
        },
        "deep_clean_app_caches" => kernel_allowed(
            "for d in /data/data/*/cache /data/data/*/code_cache /data/user_de/0/*/cache /sdcard/Android/data/*/cache; do [ -d \"$d\" ] && [ ! -L \"$d\" ] && find \"$d\" -mindepth 1 -maxdepth 1 -exec rm -rf {} + 2>/dev/null; done; true",
        ),
        "remove_hosts_module" => {
            kernel_allowed("umount -l /system/etc/hosts 2>/dev/null; rm -rf /data/adb/modules/oxied_hosts")
        }
        "set_charging_enabled" if p1 == "1" || p1 == "0" => {
            let suspend_val = if p1 == "1" { "0" } else { "1" };
            let enable_val = p1;
            kernel_allowed(format!(
                "B=/sys/class/power_supply/battery; if [ -w \"$B/input_suspend\" ]; then echo {suspend_val} > \"$B/input_suspend\"; elif [ -w \"$B/battery_charging_enabled\" ]; then echo {enable_val} > \"$B/battery_charging_enabled\"; elif [ -w \"$B/charging_enabled\" ]; then echo {enable_val} > \"$B/charging_enabled\"; else echo UNSUPPORTED_CHARGING_NODE >&2; exit 2; fi"
            ))
        }
        "set_deep_doze" => match p1 {
            "1" => kernel_allowed("dumpsys deviceidle force-idle"),
            "0" => kernel_allowed("dumpsys deviceidle unforce"),
            _ => kernel_rejected(),
        },
        "set_zram_config" if is_safe_token(p2) => match p1.parse::<u64>() {
            Ok(mb) if matches!(mb, 1024 | 2048 | 3072 | 4096) => {
                let bytes = mb * 1024 * 1024;
                kernel_allowed(format!(
                    "Z=/dev/block/zram0; [ -b \"$Z\" ] || Z=/dev/zram0; swapoff \"$Z\" 2>/dev/null || true; echo 1 > /sys/block/zram0/reset; grep -qw \"{p2}\" /sys/block/zram0/comp_algorithm 2>/dev/null && echo \"{p2}\" > /sys/block/zram0/comp_algorithm; echo {bytes} > /sys/block/zram0/disksize && mkswap \"$Z\" >/dev/null 2>&1 && swapon \"$Z\""
                ))
            }
            _ => kernel_rejected(),
        },
        "set_vm_extra" => match (p1.parse::<u32>(), p2.parse::<u32>()) {
            (Ok(vfs), Ok(dirty)) if (20..=200).contains(&vfs) && (5..=50).contains(&dirty) => {
                kernel_allowed(format!(
                    "echo {vfs} > /proc/sys/vm/vfs_cache_pressure && echo {dirty} > /proc/sys/vm/dirty_ratio"
                ))
            }
            _ => kernel_rejected(),
        },
        "compile_app"
            if (p1 == "all" || is_valid_package_name(p1))
                && matches!(p2, "speed-profile" | "speed") =>
        {
            if p1 == "all" {
                kernel_allowed("cmd package bg-dexopt-job")
            } else {
                kernel_allowed(format!("cmd package compile -m {p2} {p1}"))
            }
        }
        "run_fstrim" => kernel_allowed("fstrim -v /data 2>/dev/null || sm fstrim"),
        "set_phantom_unlock" => match p1 {
            "1" => kernel_allowed(
                "device_config set_sync_disabled_for_tests persistent 2>/dev/null || true; device_config put activity_manager max_phantom_processes 2147483647; settings put global settings_enable_monitor_phantom_procs false",
            ),
            "0" => kernel_allowed(
                "device_config set_sync_disabled_for_tests none 2>/dev/null || true; device_config put activity_manager max_phantom_processes 32; settings put global settings_enable_monitor_phantom_procs true",
            ),
            _ => kernel_rejected(),
        },
        "set_tcp_congestion" if is_safe_token(p1) && matches!(p2, "0" | "1" | "3") => {
            kernel_allowed(format!(
                "grep -qw \"{p1}\" /proc/sys/net/ipv4/tcp_available_congestion_control && echo \"{p1}\" > /proc/sys/net/ipv4/tcp_congestion_control && echo {p2} > /proc/sys/net/ipv4/tcp_fastopen"
            ))
        }
        "firewall_sync" => match parse_firewall_entries(p1) {
            Some(rules) => kernel_allowed(build_firewall_sync_script(&rules)),
            None => kernel_rejected(),
        },
        "firewall_clear" => kernel_allowed(concat!(
            "iptables -D OUTPUT -j OXIED_FW 2>/dev/null || true\n",
            "iptables -F OXIED_FW 2>/dev/null || true\n",
            "iptables -X OXIED_FW 2>/dev/null || true\n",
            "ip6tables -D OUTPUT -j OXIED_FW 2>/dev/null || true\n",
            "ip6tables -F OXIED_FW 2>/dev/null || true\n",
            "ip6tables -X OXIED_FW 2>/dev/null || true"
        )),
        "set_powerkeeper_tame" => match p1 {
            "1" => kernel_allowed(
                "for C in com.miui.powerkeeper/com.miui.powerkeeper.PowerKeeperBackgroundService com.miui.powerkeeper/com.miui.powerkeeper.WakelockManagerService com.miui.powerkeeper/com.miui.powerkeeper.cloudcontrol.CloudUpdateReceiver com.miui.powerkeeper/com.miui.powerkeeper.thermalconfig.ThermalConfigReceiver; do pm disable \"$C\" >/dev/null 2>&1 || true; done; am force-stop com.miui.powerkeeper >/dev/null 2>&1 || true",
            ),
            "0" => kernel_allowed(
                "for C in com.miui.powerkeeper/com.miui.powerkeeper.PowerKeeperBackgroundService com.miui.powerkeeper/com.miui.powerkeeper.WakelockManagerService com.miui.powerkeeper/com.miui.powerkeeper.cloudcontrol.CloudUpdateReceiver com.miui.powerkeeper/com.miui.powerkeeper.thermalconfig.ThermalConfigReceiver; do pm enable \"$C\" >/dev/null 2>&1 || true; done",
            ),
            _ => kernel_rejected(),
        },
        "set_ui_smoothness"
            if matches!(p1, "0.0" | "0.5" | "0.7" | "1.0") && matches!(p2, "0" | "1") =>
        {
            let miui_rate = if p2 == "1" { "2" } else { "1" };
            let gl_bp = if p2 == "1" { "0" } else { "1" };
            kernel_allowed(format!(
                "settings put global window_animation_scale {p1} && settings put global transition_animation_scale {p1} && settings put global animator_duration_scale {p1} && settings put system miui_home_animation_rate {miui_rate} >/dev/null 2>&1 || true; setprop debug.sf.disable_backpressure 1 2>/dev/null || true; setprop debug.sf.latch_unsignaled 1 2>/dev/null || true; setprop debug.sf.enable_gl_backpressure {gl_bp} 2>/dev/null || true"
            ))
        }
        "set_io_log_quiet" => match p1 {
            "1" => kernel_allowed(
                "for B in /sys/block/sd* /sys/block/mmcblk* /sys/block/zram* /sys/block/dm-*; do [ -w \"$B/queue/iostats\" ] && echo 0 > \"$B/queue/iostats\"; [ -w \"$B/queue/add_random\" ] && echo 0 > \"$B/queue/add_random\"; done; [ -w /proc/sys/kernel/printk ] && echo \"0 0 0 0\" > /proc/sys/kernel/printk; logcat -c >/dev/null 2>&1 || true",
            ),
            "0" => kernel_allowed(
                "for B in /sys/block/sd* /sys/block/mmcblk* /sys/block/zram* /sys/block/dm-*; do [ -w \"$B/queue/iostats\" ] && echo 1 > \"$B/queue/iostats\"; done; [ -w /proc/sys/kernel/printk ] && echo \"4 4 1 4\" > /proc/sys/kernel/printk; true",
            ),
            _ => kernel_rejected(),
        },
        "apply_6gb_ram_profile" => match p1 {
            "" | "vm_only" => kernel_allowed(
                "echo 35 > /proc/sys/vm/swappiness && echo 80 > /proc/sys/vm/vfs_cache_pressure && echo 20 > /proc/sys/vm/dirty_ratio; setprop persist.miui.extm.enable 0 2>/dev/null || true",
            ),
            "with_zram" => kernel_allowed(
                "echo 35 > /proc/sys/vm/swappiness && echo 80 > /proc/sys/vm/vfs_cache_pressure && echo 20 > /proc/sys/vm/dirty_ratio; setprop persist.miui.extm.enable 0 2>/dev/null || true; Z=/dev/block/zram0; [ -b \"$Z\" ] || Z=/dev/zram0; swapoff \"$Z\" 2>/dev/null || true; echo 1 > /sys/block/zram0/reset; grep -qw \"lz4\" /sys/block/zram0/comp_algorithm 2>/dev/null && echo \"lz4\" > /sys/block/zram0/comp_algorithm; echo 2147483648 > /sys/block/zram0/disksize && mkswap \"$Z\" >/dev/null 2>&1 && swapon \"$Z\"",
            ),
            _ => kernel_rejected(),
        },
        "read_game_hud_telemetry" => kernel_allowed(concat!(
            "DRM=$(cat /sys/class/drm/sde-crtc-0/measured_fps 2>/dev/null | sed -n 's/.*fps:[[:space:]]*\\([0-9.]*\\).*/\\1/p' | head -n 1)\n",
            "SF=$(service call SurfaceFlinger 1013 2>/dev/null | sed -n 's/.*Parcel(\\([0-9a-fA-F]*\\).*/\\1/p' | head -n 1)\n",
            "P4=/sys/devices/system/cpu/cpufreq/policy4; [ -d \"$P4\" ] || P4=/sys/devices/system/cpu/cpu4/cpufreq\n",
            "TCPU=\"\"; TBAT=\"\"\n",
            "for Z in /sys/class/thermal/thermal_zone*; do\n",
            "  [ -r \"$Z/type\" ] && [ -r \"$Z/temp\" ] || continue\n",
            "  ZT=$(cat \"$Z/type\" 2>/dev/null | tr 'A-Z' 'a-z' | tr -d ' \\t\\r\\n')\n",
            "  case \"$ZT\" in\n",
            "    cpu*|cpuss*) [ -z \"$TCPU\" ] && TCPU=$(cat \"$Z/temp\" 2>/dev/null | tr -d ' \\t\\r\\n') ;;\n",
            "    battery) [ -z \"$TBAT\" ] && TBAT=$(cat \"$Z/temp\" 2>/dev/null | tr -d ' \\t\\r\\n') ;;\n",
            "  esac\n",
            "done\n",
            "B=/sys/class/power_supply/battery; CHG_SUS=0\n",
            "if [ -r \"$B/input_suspend\" ] && [ \"$(cat \"$B/input_suspend\" 2>/dev/null | tr -d ' \\t\\r\\n')\" = \"1\" ]; then CHG_SUS=1\n",
            "elif [ -r \"$B/battery_charging_enabled\" ] && [ \"$(cat \"$B/battery_charging_enabled\" 2>/dev/null | tr -d ' \\t\\r\\n')\" = \"0\" ]; then CHG_SUS=1\n",
            "elif [ -r \"$B/charging_enabled\" ] && [ \"$(cat \"$B/charging_enabled\" 2>/dev/null | tr -d ' \\t\\r\\n')\" = \"0\" ]; then CHG_SUS=1; fi\n",
            "echo \"DRM_FPS=$DRM\"\n",
            "echo \"SF_HEX=$SF\"\n",
            "echo \"CPU_TEMP=$TCPU\"\n",
            "echo \"BAT_TEMP=$TBAT\"\n",
            "echo \"CHG_SUSPENDED=$CHG_SUS\"\n",
            "echo \"CPU4_GOV=$(cat \"$P4/scaling_governor\" 2>/dev/null | tr -d ' \\t\\r\\n')\""
        )),
        "capture_screen" if p1 == "oxied_scan.png" => kernel_allowed(
            "mkdir -p /data/data/com.oxied.app/cache && screencap -p /data/data/com.oxied.app/cache/oxied_scan.png && chmod 644 /data/data/com.oxied.app/cache/oxied_scan.png && echo /data/data/com.oxied.app/cache/oxied_scan.png",
        ),
        _ => kernel_rejected(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_buildKernelCommand(
    mut env: JNIEnv,
    _class: JClass,
    action: JString,
    param1: JString,
    param2: JString,
) -> jstring {
    let action_str: String = env
        .get_string(&action)
        .map(|s| s.into())
        .unwrap_or_default();
    let param1_str: String = env
        .get_string(&param1)
        .map(|s| s.into())
        .unwrap_or_default();
    let param2_str: String = env
        .get_string(&param2)
        .map(|s| s.into())
        .unwrap_or_default();

    let plan = build_kernel_command_internal(&action_str, &param1_str, &param2_str);
    let json = serde_json::to_string(&plan).unwrap_or_else(|_| {
        "{\"allowed\":false,\"script\":\"\",\"reason\":\"Serialization error\"}".to_string()
    });
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_package_validation() {
        assert!(is_valid_package_name("com.miui.analytics"));
        assert!(is_valid_package_name("a.b"));
        assert!(is_valid_package_name("com.example_1.app2"));
        assert!(!is_valid_package_name("android"));
        assert!(!is_valid_package_name("ab"));
        assert!(!is_valid_package_name(".com.foo"));
        assert!(!is_valid_package_name("com.foo."));
        assert!(!is_valid_package_name("com..foo"));
        assert!(!is_valid_package_name("com.foo;rm -rf"));
    }

    #[test]
    fn test_validate_shizuku_command() {
        let ping = validate_shizuku_command_internal("ping_id", "");
        assert!(ping.allowed);
        assert_eq!(ping.args, vec!["id"]);

        let trim = validate_shizuku_command_internal("trim_caches", "");
        assert!(trim.allowed);
        assert_eq!(trim.args, vec!["pm", "trim-caches", "999999999999"]);

        let cmd_trim = validate_shizuku_command_internal("cmd_trim_caches", "");
        assert!(cmd_trim.allowed);
        assert_eq!(cmd_trim.args, vec!["cmd", "package", "trim-caches", "999999999999"]);

        let stop_ok = validate_shizuku_command_internal("force_stop", "com.whatsapp");
        assert!(stop_ok.allowed);
        assert_eq!(stop_ok.args, vec!["am", "force-stop", "com.whatsapp"]);

        let stop_blocked = validate_shizuku_command_internal("force_stop", "com.miui.home");
        assert!(!stop_blocked.allowed);
        assert!(stop_blocked.args.is_empty());

        let disable_blocked = validate_shizuku_command_internal("disable_pkg", "com.oxied.app");
        assert!(!disable_blocked.allowed);

        let disable_ok = validate_shizuku_command_internal("disable_pkg", "com.miui.msa.global");
        assert!(disable_ok.allowed);
        assert_eq!(
            disable_ok.args,
            vec!["pm", "disable-user", "--user", "0", "com.miui.msa.global"]
        );

        let enable_ok = validate_shizuku_command_internal("enable_pkg", "com.miui.msa.global");
        assert!(enable_ok.allowed);
        assert_eq!(enable_ok.args, vec!["pm", "enable", "com.miui.msa.global"]);

        let unknown = validate_shizuku_command_internal("rm_rf", "/");
        assert!(!unknown.allowed);

        let perf_on = validate_shizuku_command_internal("perf_mode_on", "");
        assert!(perf_on.allowed);
        assert_eq!(
            perf_on.args,
            vec!["cmd", "power", "set-fixed-performance-mode-enabled", "true"]
        );

        let perf_off = validate_shizuku_command_internal("perf_mode_off", "");
        assert!(perf_off.allowed);
        assert_eq!(
            perf_off.args,
            vec!["cmd", "power", "set-fixed-performance-mode-enabled", "false"]
        );
    }

    #[test]
    fn test_critical_package_rejection() {
        let new_critical = [
            "com.google.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.xiaomi.account",
            "com.miui.system",
            "com.miui.core",
            "com.android.vending",
        ];
        for pkg in new_critical {
            let stop_res = validate_shizuku_command_internal("force_stop", pkg);
            assert!(!stop_res.allowed, "force_stop should reject {pkg}");
            assert!(stop_res.args.is_empty());

            let disable_res = validate_shizuku_command_internal("disable_pkg", pkg);
            assert!(!disable_res.allowed, "disable_pkg should reject {pkg}");
            assert!(disable_res.args.is_empty());
        }
    }

    #[test]
    fn test_generate_hosts_blocklist() {
        {
            let mut guard = rules_store().write().unwrap();
            guard.whitelist.clear();
            guard.blocklist.clear();
            guard.whitelist.insert("doubleclick.net".to_string());
            guard.whitelist.insert("custom-allow.example".to_string());
            guard.blocklist.insert("ads.custom.test".to_string());
            guard.blocklist.insert("doubleclick.net".to_string());
            guard.blocklist.insert("sub.custom-allow.example".to_string());
            guard.blocklist.insert("ad.xiaomi.com".to_string()); // duplicate with BLOCKED_SUFFIXES
        }

        let hosts = generate_hosts_blocklist_internal();
        assert!(hosts.starts_with("127.0.0.1 localhost\n::1 ip6-localhost\n# Oxied Systemless Hosts\n"));

        let entries: Vec<&str> = hosts.lines().skip(3).collect();
        assert!(entries.contains(&"0.0.0.0 ads.custom.test"));
        assert!(entries.contains(&"0.0.0.0 ad.xiaomi.com"));
        assert!(!entries.contains(&"0.0.0.0 doubleclick.net"));
        assert!(!entries.contains(&"0.0.0.0 sub.custom-allow.example"));

        // Verify sorted and deduplicated
        let mut sorted = entries.clone();
        sorted.sort();
        sorted.dedup();
        assert_eq!(entries, sorted);

        // Clean up global store
        if let Ok(mut guard) = rules_store().write() {
            guard.whitelist.clear();
            guard.blocklist.clear();
        }
    }

    #[test]
    fn test_is_safe_token() {
        assert!(is_safe_token("schedutil"));
        assert!(is_safe_token("msm-adreno-tz"));
        assert!(is_safe_token("mq-deadline"));
        assert!(is_safe_token("cfq_1"));
        assert!(!is_safe_token("a"));
        assert!(!is_safe_token(&"a".repeat(33)));
        assert!(!is_safe_token("schedutil;reboot"));
        assert!(!is_safe_token("foo bar"));
        assert!(!is_safe_token("foo$(id)"));
    }

    #[test]
    fn test_build_kernel_command() {
        let chk = build_kernel_command_internal("check_root", "", "");
        assert!(chk.allowed);
        assert_eq!(chk.script, "id");

        let snap = build_kernel_command_internal("read_kernel_snapshot", "", "");
        assert!(snap.allowed);
        for key in [
            "KERNEL=",
            "CPU0_GOV=",
            "CPU0_CUR=",
            "CPU0_MAX=",
            "CPU0_AVAIL=",
            "CPU4_GOV=",
            "CPU4_CUR=",
            "CPU4_MAX=",
            "CPU4_AVAIL=",
            "GPU_GOV=",
            "GPU_CUR=",
            "GPU_AVAIL=",
            "SWAPPINESS=",
            "ZRAM_BYTES=",
            "IO_SCHED=",
            "IO_READAHEAD=",
            "HOSTS_ACTIVE=",
        ] {
            assert!(snap.script.contains(key), "snapshot missing {key}");
        }

        for profile in ["powersave", "balanced", "performance"] {
            let p = build_kernel_command_internal("apply_profile", profile, "");
            assert!(p.allowed, "profile {profile} should be allowed");
        }
        assert!(!build_kernel_command_internal("apply_profile", "turbo", "").allowed);

        let cpu_ok = build_kernel_command_internal("set_cpu_governor", "0", "schedutil");
        assert!(cpu_ok.allowed);
        assert!(cpu_ok.script.contains("policy0"));
        assert!(cpu_ok.script.contains("schedutil"));

        let cpu_bad_inject = build_kernel_command_internal("set_cpu_governor", "0", "schedutil;reboot");
        assert!(!cpu_bad_inject.allowed);
        assert!(cpu_bad_inject.script.is_empty());
        assert_eq!(cpu_bad_inject.reason, "Invalid or unsafe kernel parameter");

        let cpu_bad_cluster = build_kernel_command_internal("set_cpu_governor", "2", "schedutil");
        assert!(!cpu_bad_cluster.allowed);

        let gpu_ok = build_kernel_command_internal("set_gpu_governor", "msm-adreno-tz", "");
        assert!(gpu_ok.allowed);
        assert!(!build_kernel_command_internal("set_gpu_governor", "perf|id", "").allowed);

        assert!(build_kernel_command_internal("drop_caches", "1", "").allowed);
        assert!(build_kernel_command_internal("drop_caches", "3", "").allowed);
        assert!(!build_kernel_command_internal("drop_caches", "2", "").allowed);

        let swap_ok = build_kernel_command_internal("set_swappiness", "60", "");
        assert!(swap_ok.allowed);
        assert_eq!(swap_ok.script, "echo 60 > /proc/sys/vm/swappiness");

        let swap_high = build_kernel_command_internal("set_swappiness", "999", "");
        assert!(!swap_high.allowed);
        assert!(swap_high.script.is_empty());
        assert!(!build_kernel_command_internal("set_swappiness", "9", "").allowed);

        let io_ok = build_kernel_command_internal("set_io_scheduler", "mq-deadline", "512");
        assert!(io_ok.allowed);
        assert!(io_ok.script.contains("mq-deadline"));
        assert!(io_ok.script.contains("512"));
        assert!(!build_kernel_command_internal("set_io_scheduler", "bfq", "300").allowed);

        let clean = build_kernel_command_internal("deep_clean_app_caches", "", "");
        assert!(clean.allowed);
        assert!(!clean.script.contains("databases"));
        assert!(!clean.script.contains("shared_prefs"));

        let rm_hosts = build_kernel_command_internal("remove_hosts_module", "", "");
        assert!(rm_hosts.allowed);
        assert!(rm_hosts.script.contains("/data/adb/modules/oxied_hosts"));

        let bad_act = build_kernel_command_internal("format_userdata", "", "");
        assert!(!bad_act.allowed);
        assert!(bad_act.script.is_empty());
    }

    #[test]
    fn test_read_kernel_snapshot_v4_keys() {
        let snap = build_kernel_command_internal("read_kernel_snapshot", "", "");
        assert!(snap.allowed);
        for key in [
            "THERM_CPU=",
            "THERM_GPU=",
            "THERM_BAT=",
            "THERM_SKIN=",
            "CHG_SUSPENDED=",
            "CHG_NODE_SUPPORTED=",
            "ZRAM_COMP=",
            "VFS_PRESSURE=",
            "DIRTY_RATIO=",
            "PHANTOM_MAX=",
            "TCP_CONG=",
            "TCP_AVAIL=",
            "TCP_FASTOPEN=",
        ] {
            assert!(snap.script.contains(key), "snapshot missing v4 key {key}");
        }
    }

    #[test]
    fn test_set_charging_enabled_and_deep_doze() {
        let chg_on = build_kernel_command_internal("set_charging_enabled", "1", "");
        assert!(chg_on.allowed);
        assert!(chg_on.script.contains("input_suspend"));
        assert!(chg_on.script.contains("echo 0 > \"$B/input_suspend\""));
        assert!(chg_on.script.contains("echo 1 > \"$B/battery_charging_enabled\""));
        assert!(chg_on.script.contains("echo 1 > \"$B/charging_enabled\""));
        assert!(chg_on.script.contains("UNSUPPORTED_CHARGING_NODE"));
        assert!(chg_on.script.contains("exit 2"));

        let chg_off = build_kernel_command_internal("set_charging_enabled", "0", "");
        assert!(chg_off.allowed);
        assert!(chg_off.script.contains("echo 1 > \"$B/input_suspend\""));
        assert!(chg_off.script.contains("echo 0 > \"$B/battery_charging_enabled\""));
        assert!(chg_off.script.contains("echo 0 > \"$B/charging_enabled\""));

        assert!(!build_kernel_command_internal("set_charging_enabled", "2", "").allowed);
        assert!(!build_kernel_command_internal("set_charging_enabled", "", "").allowed);

        let doze_on = build_kernel_command_internal("set_deep_doze", "1", "");
        assert!(doze_on.allowed);
        assert_eq!(doze_on.script, "dumpsys deviceidle force-idle");

        let doze_off = build_kernel_command_internal("set_deep_doze", "0", "");
        assert!(doze_off.allowed);
        assert_eq!(doze_off.script, "dumpsys deviceidle unforce");

        assert!(!build_kernel_command_internal("set_deep_doze", "true", "").allowed);
    }

    #[test]
    fn test_zram_vm_compile_fstrim_phantom() {
        for (mb, bytes) in [
            ("1024", "1073741824"),
            ("2048", "2147483648"),
            ("3072", "3221225472"),
            ("4096", "4294967296"),
        ] {
            let z = build_kernel_command_internal("set_zram_config", mb, "lz4");
            assert!(z.allowed, "zram {mb} MB should be allowed");
            assert!(z.script.contains(bytes));
            assert!(z.script.contains("lz4"));
            assert!(z.script.contains("mkswap"));
            assert!(z.script.contains("swapon"));
        }

        for bad_mb in ["0", "512", "1536", "8192", "2048;id", "abc"] {
            assert!(
                !build_kernel_command_internal("set_zram_config", bad_mb, "lz4").allowed,
                "zram {bad_mb} should be rejected"
            );
        }
        assert!(!build_kernel_command_internal("set_zram_config", "2048", "lz4;reboot").allowed);
        assert!(!build_kernel_command_internal("set_zram_config", "2048", "").allowed);

        let vm_ok = build_kernel_command_internal("set_vm_extra", "20", "5");
        assert!(vm_ok.allowed);
        assert!(build_kernel_command_internal("set_vm_extra", "200", "50").allowed);
        assert!(!build_kernel_command_internal("set_vm_extra", "19", "10").allowed);
        assert!(!build_kernel_command_internal("set_vm_extra", "201", "10").allowed);
        assert!(!build_kernel_command_internal("set_vm_extra", "100", "4").allowed);
        assert!(!build_kernel_command_internal("set_vm_extra", "100", "51").allowed);

        let comp_all = build_kernel_command_internal("compile_app", "all", "speed-profile");
        assert!(comp_all.allowed);
        assert_eq!(comp_all.script, "cmd package bg-dexopt-job");

        let comp_pkg = build_kernel_command_internal("compile_app", "com.whatsapp", "speed");
        assert!(comp_pkg.allowed);
        assert_eq!(comp_pkg.script, "cmd package compile -m speed com.whatsapp");

        assert!(!build_kernel_command_internal("compile_app", "android", "speed").allowed);
        assert!(!build_kernel_command_internal("compile_app", "com.bad;rm", "speed").allowed);
        assert!(!build_kernel_command_internal("compile_app", "com.whatsapp", "everything").allowed);
        assert!(!build_kernel_command_internal("compile_app", "all", "everything").allowed);

        let fstrim = build_kernel_command_internal("run_fstrim", "", "");
        assert!(fstrim.allowed);
        assert_eq!(fstrim.script, "fstrim -v /data 2>/dev/null || sm fstrim");

        let ph_on = build_kernel_command_internal("set_phantom_unlock", "1", "");
        assert!(ph_on.allowed);
        assert!(ph_on.script.contains("2147483647"));
        assert!(ph_on.script.contains("settings_enable_monitor_phantom_procs false"));

        let ph_off = build_kernel_command_internal("set_phantom_unlock", "0", "");
        assert!(ph_off.allowed);
        assert!(ph_off.script.contains("max_phantom_processes 32"));
        assert!(ph_off.script.contains("settings_enable_monitor_phantom_procs true"));

        assert!(!build_kernel_command_internal("set_phantom_unlock", "2", "").allowed);
    }

    #[test]
    fn test_tcp_congestion_and_firewall() {
        for fo in ["0", "1", "3"] {
            let tcp = build_kernel_command_internal("set_tcp_congestion", "bbr", fo);
            assert!(tcp.allowed, "fastopen {fo} should be allowed");
            assert!(tcp.script.contains("bbr"));
            assert!(tcp.script.contains(&format!("echo {fo} > /proc/sys/net/ipv4/tcp_fastopen")));
        }
        assert!(!build_kernel_command_internal("set_tcp_congestion", "bbr", "2").allowed);
        assert!(!build_kernel_command_internal("set_tcp_congestion", "bbr;id", "3").allowed);
        assert!(!build_kernel_command_internal("set_tcp_congestion", "x", "3").allowed);

        // UID < 10000 must ALWAYS be rejected
        for bad_fw in [
            "0:3",
            "1000:3",
            "9999:1",
            "10100:1,9999:2",
            "100000:1",
            "10100:0",
            "10100:4",
            "10100",
            "10100:1,",
            ",10100:1",
            "10100:1:2",
            "abc:1",
        ] {
            let res = build_kernel_command_internal("firewall_sync", bad_fw, "");
            assert!(!res.allowed, "firewall_sync should reject {bad_fw}");
            assert!(res.script.is_empty());
        }

        let fw_clear_sync = build_kernel_command_internal("firewall_sync", "", "");
        assert!(fw_clear_sync.allowed);
        assert!(fw_clear_sync.script.contains("iptables -F OXIED_FW"));
        assert!(fw_clear_sync.script.contains("ip6tables -F OXIED_FW"));
        assert!(!fw_clear_sync.script.contains("-A OXIED_FW"));

        let fw_ok = build_kernel_command_internal("firewall_sync", "10000:1,10123:2,99999:3", "");
        assert!(fw_ok.allowed);
        assert!(fw_ok.script.contains("iptables -N OXIED_FW 2>/dev/null || true"));
        assert!(fw_ok.script.contains("ip6tables -N OXIED_FW 2>/dev/null || true"));
        assert!(fw_ok.script.contains("iptables -A OXIED_FW -o wlan+ -m owner --uid-owner 10000 -j REJECT"));
        assert!(fw_ok.script.contains("ip6tables -A OXIED_FW -o wlan+ -m owner --uid-owner 10000 -j REJECT"));
        assert!(fw_ok.script.contains("iptables -A OXIED_FW -o rmnet+ -m owner --uid-owner 10123 -j REJECT"));
        assert!(fw_ok.script.contains("iptables -A OXIED_FW -o ccmni+ -m owner --uid-owner 10123 -j REJECT"));
        assert!(fw_ok.script.contains("ip6tables -A OXIED_FW -o rmnet+ -m owner --uid-owner 10123 -j REJECT"));
        assert!(fw_ok.script.contains("ip6tables -A OXIED_FW -o ccmni+ -m owner --uid-owner 10123 -j REJECT"));
        assert!(fw_ok.script.contains("iptables -A OXIED_FW ! -o lo -m owner --uid-owner 99999 -j REJECT"));
        assert!(fw_ok.script.contains("ip6tables -A OXIED_FW ! -o lo -m owner --uid-owner 99999 -j REJECT"));

        let fw_clr = build_kernel_command_internal("firewall_clear", "", "");
        assert!(fw_clr.allowed);
        assert!(fw_clr.script.contains("iptables -D OUTPUT -j OXIED_FW"));
        assert!(fw_clr.script.contains("ip6tables -D OUTPUT -j OXIED_FW"));
    }

    #[test]
    fn test_batch13_miui14_and_6gb_commands() {
        assert!(CRITICAL_MIUI_PACKAGES.contains(&"com.miui.powerkeeper"));
        assert!(CRITICAL_MIUI_PACKAGES.contains(&"com.miui.securitycenter"));

        let snap = build_kernel_command_internal("read_kernel_snapshot", "", "");
        assert!(snap.allowed);
        for key in ["PK_TAMED=", "ANIM_SCALE=", "MIUI_ANIM_RATE=", "IOSTATS_OFF="] {
            assert!(snap.script.contains(key), "snapshot missing batch13 key {key}");
        }

        // set_powerkeeper_tame
        let pk_on = build_kernel_command_internal("set_powerkeeper_tame", "1", "");
        assert!(pk_on.allowed);
        assert!(pk_on.script.contains("pm disable"));
        assert!(pk_on.script.contains("PowerKeeperBackgroundService"));
        assert!(pk_on.script.contains("am force-stop com.miui.powerkeeper"));
        assert!(!pk_on.script.contains("pm disable-user"));
        assert!(!pk_on.script.contains("pm uninstall"));

        let pk_off = build_kernel_command_internal("set_powerkeeper_tame", "0", "");
        assert!(pk_off.allowed);
        assert!(pk_off.script.contains("pm enable"));
        assert!(pk_off.script.contains("ThermalConfigReceiver"));
        assert!(!pk_off.script.contains("pm disable-user"));
        assert!(!pk_off.script.contains("pm uninstall"));

        for bad_pk in ["", "2", "true", "1;reboot"] {
            let rej = build_kernel_command_internal("set_powerkeeper_tame", bad_pk, "");
            assert!(!rej.allowed, "set_powerkeeper_tame should reject {bad_pk}");
            assert!(rej.script.is_empty());
        }

        // set_ui_smoothness
        for scale in ["0.0", "0.5", "0.7", "1.0"] {
            let ui_fast = build_kernel_command_internal("set_ui_smoothness", scale, "1");
            assert!(ui_fast.allowed, "scale {scale} fast should be allowed");
            assert!(ui_fast.script.contains(&format!("window_animation_scale {scale}")));
            assert!(ui_fast.script.contains("miui_home_animation_rate 2"));
            assert!(ui_fast.script.contains("enable_gl_backpressure 0"));

            let ui_norm = build_kernel_command_internal("set_ui_smoothness", scale, "0");
            assert!(ui_norm.allowed, "scale {scale} normal should be allowed");
            assert!(ui_norm.script.contains(&format!("animator_duration_scale {scale}")));
            assert!(ui_norm.script.contains("miui_home_animation_rate 1"));
            assert!(ui_norm.script.contains("enable_gl_backpressure 1"));
        }
        for (bad_s, bad_f) in [("0.25", "1"), ("2.0", "0"), ("0.5;id", "1"), ("0.5", "2"), ("0.5", "")] {
            let rej = build_kernel_command_internal("set_ui_smoothness", bad_s, bad_f);
            assert!(!rej.allowed, "set_ui_smoothness should reject ({bad_s}, {bad_f})");
            assert!(rej.script.is_empty());
        }

        // set_io_log_quiet
        let io_on = build_kernel_command_internal("set_io_log_quiet", "1", "");
        assert!(io_on.allowed);
        assert!(io_on.script.contains("echo 0 > \"$B/queue/iostats\""));
        assert!(io_on.script.contains("echo \"0 0 0 0\" > /proc/sys/kernel/printk"));
        assert!(io_on.script.contains("logcat -c"));

        let io_off = build_kernel_command_internal("set_io_log_quiet", "0", "");
        assert!(io_off.allowed);
        assert!(io_off.script.contains("echo 1 > \"$B/queue/iostats\""));
        assert!(io_off.script.contains("echo \"4 4 1 4\" > /proc/sys/kernel/printk"));

        for bad_io in ["", "2", "1;id"] {
            let rej = build_kernel_command_internal("set_io_log_quiet", bad_io, "");
            assert!(!rej.allowed, "set_io_log_quiet should reject {bad_io}");
            assert!(rej.script.is_empty());
        }

        // apply_6gb_ram_profile
        for mode in ["", "vm_only"] {
            let ram_vm = build_kernel_command_internal("apply_6gb_ram_profile", mode, "");
            assert!(ram_vm.allowed, "mode '{mode}' should be allowed");
            assert!(ram_vm.script.contains("echo 35 > /proc/sys/vm/swappiness"));
            assert!(ram_vm.script.contains("echo 80 > /proc/sys/vm/vfs_cache_pressure"));
            assert!(ram_vm.script.contains("echo 20 > /proc/sys/vm/dirty_ratio"));
            assert!(ram_vm.script.contains("setprop persist.miui.extm.enable 0"));
            assert!(!ram_vm.script.contains("mkswap"));
        }

        let ram_zram = build_kernel_command_internal("apply_6gb_ram_profile", "with_zram", "");
        assert!(ram_zram.allowed);
        assert!(ram_zram.script.contains("echo 35 > /proc/sys/vm/swappiness"));
        assert!(ram_zram.script.contains("setprop persist.miui.extm.enable 0"));
        assert!(ram_zram.script.contains("echo 2147483648 > /sys/block/zram0/disksize"));
        assert!(ram_zram.script.contains("mkswap \"$Z\""));
        assert!(ram_zram.script.contains("swapon \"$Z\""));

        for bad_ram in ["zram_only", "with_zram;id", "4gb"] {
            let rej = build_kernel_command_internal("apply_6gb_ram_profile", bad_ram, "");
            assert!(!rej.allowed, "apply_6gb_ram_profile should reject {bad_ram}");
            assert!(rej.script.is_empty());
        }
    }

    #[test]
    fn test_batch14_game_hud_telemetry() {
        let hud = build_kernel_command_internal("read_game_hud_telemetry", "", "");
        assert!(hud.allowed);
        for key in [
            "DRM_FPS=",
            "SF_HEX=",
            "CPU_TEMP=",
            "BAT_TEMP=",
            "CHG_SUSPENDED=",
            "CPU4_GOV=",
        ] {
            assert!(hud.script.contains(key), "game hud telemetry missing {key}");
        }
    }

    #[test]
    fn test_batch15_mlbb_and_screencap() {
        let cap_ok = build_kernel_command_internal("capture_screen", "oxied_scan.png", "");
        assert!(cap_ok.allowed);
        assert!(cap_ok.script.contains("screencap -p /data/data/com.oxied.app/cache/oxied_scan.png"));
        assert!(!build_kernel_command_internal("capture_screen", "/sdcard/x.png", "").allowed);

        let advice = analyze_mlbb_counter_internal("Enemy: Estes, Fanny, Cecilion", "", "tank");
        assert!(advice.detected_heroes.contains(&"Estes".to_string()));
        assert!(advice.detected_heroes.contains(&"Fanny".to_string()));
        assert!(advice.detected_heroes.contains(&"Cecilion".to_string()));
        assert!(advice.items.iter().any(|i| i.name == "Dominance Ice"));
        assert!(advice.items.iter().any(|i| i.name == "Antique Cuirass"));
        assert!(advice.items.iter().any(|i| i.name == "Athena's Shield"));

        let manual = analyze_mlbb_counter_internal("", "high_regen,crit_as", "marksman");
        assert!(manual.detected_heroes.is_empty());
        assert!(manual.items.iter().any(|i| i.name == "Sea Halberd"));
        assert!(manual.items.iter().any(|i| i.name == "Wind of Nature"));
    }
}

#[derive(Serialize)]
struct MlbbItemAdvice {
    name: String,
    reason: String,
    priority: u8,
}

#[derive(Serialize)]
struct MlbbAdviceReport {
    detected_heroes: Vec<String>,
    active_tags: Vec<String>,
    items: Vec<MlbbItemAdvice>,
}

const MLBB_HERO_TAGS: &[(&str, &[&str])] = &[
    ("aamon", &["burst_magic"]),
    ("akai", &["high_hp_tank", "heavy_cc"]),
    ("aldous", &["phy_burst"]),
    ("alice", &["high_regen", "dps_magic"]),
    ("alpha", &["high_regen", "phy_burst"]),
    ("alucard", &["high_regen", "phy_burst"]),
    ("angela", &["high_regen"]),
    ("argus", &["crit_as"]),
    ("arlott", &["phy_burst", "heavy_cc", "high_regen"]),
    ("atlas", &["high_hp_tank", "heavy_cc"]),
    ("aulus", &["crit_as", "phy_burst"]),
    ("aurora", &["burst_magic", "heavy_cc"]),
    ("badang", &["phy_burst", "heavy_cc"]),
    ("balmond", &["high_regen", "high_hp_tank"]),
    ("bane", &["phy_burst", "burst_magic"]),
    ("barats", &["high_hp_tank"]),
    ("baxia", &["high_hp_tank", "high_regen"]),
    ("beatrix", &["phy_burst"]),
    ("belerick", &["high_hp_tank", "heavy_cc"]),
    ("benedetta", &["phy_burst"]),
    ("brody", &["phy_burst"]),
    ("bruno", &["crit_as"]),
    ("carmilla", &["high_hp_tank", "heavy_cc"]),
    ("cecilion", &["burst_magic"]),
    ("chang'e", &["dps_magic"]),
    ("chip", &["high_hp_tank", "heavy_cc"]),
    ("chou", &["phy_burst", "heavy_cc"]),
    ("cici", &["high_regen", "phy_burst"]),
    ("claude", &["crit_as"]),
    ("clint", &["phy_burst"]),
    ("cyclops", &["dps_magic"]),
    ("diggie", &["burst_magic"]),
    ("dyrroth", &["phy_burst", "high_regen"]),
    ("edith", &["high_hp_tank", "dps_magic"]),
    ("esmeralda", &["high_regen", "dps_magic"]),
    ("estes", &["high_regen"]),
    ("eudora", &["burst_magic", "heavy_cc"]),
    ("fanny", &["phy_burst"]),
    ("faramis", &["burst_magic"]),
    ("floryn", &["high_regen"]),
    ("franco", &["heavy_cc", "high_hp_tank"]),
    ("fredrinn", &["high_regen", "high_hp_tank", "heavy_cc"]),
    ("freya", &["crit_as", "phy_burst"]),
    ("gatotkaca", &["high_hp_tank", "heavy_cc"]),
    ("gloo", &["high_hp_tank", "high_regen"]),
    ("gord", &["dps_magic"]),
    ("granger", &["phy_burst"]),
    ("grock", &["high_hp_tank", "heavy_cc"]),
    ("guinevere", &["burst_magic", "heavy_cc"]),
    ("gusion", &["burst_magic"]),
    ("hanabi", &["crit_as"]),
    ("hanzo", &["phy_burst"]),
    ("harith", &["dps_magic"]),
    ("harley", &["burst_magic"]),
    ("hayabusa", &["phy_burst"]),
    ("helcurt", &["phy_burst"]),
    ("hilda", &["high_hp_tank", "high_regen"]),
    ("hylos", &["high_hp_tank", "high_regen"]),
    ("irithel", &["crit_as"]),
    ("ixia", &["crit_as"]),
    ("jawhead", &["phy_burst", "heavy_cc"]),
    ("johnson", &["high_hp_tank", "heavy_cc"]),
    ("joy", &["burst_magic"]),
    ("julian", &["burst_magic", "high_regen"]),
    ("kadita", &["burst_magic", "heavy_cc"]),
    ("kagura", &["burst_magic", "heavy_cc"]),
    ("kaja", &["heavy_cc", "burst_magic"]),
    ("karina", &["burst_magic"]),
    ("karrie", &["crit_as", "high_hp_tank"]),
    ("khaleed", &["high_regen", "phy_burst"]),
    ("khufra", &["high_hp_tank", "heavy_cc"]),
    ("kimmy", &["dps_magic"]),
    ("lancelot", &["phy_burst"]),
    ("lapu-lapu", &["phy_burst"]),
    ("layla", &["crit_as"]),
    ("leomord", &["phy_burst"]),
    ("lesley", &["phy_burst", "crit_as"]),
    ("ling", &["crit_as", "phy_burst"]),
    ("lolita", &["high_hp_tank", "heavy_cc"]),
    ("lukas", &["high_regen", "phy_burst"]),
    ("lunox", &["dps_magic", "burst_magic"]),
    ("luo yi", &["burst_magic", "heavy_cc"]),
    ("lylia", &["dps_magic"]),
    ("martis", &["phy_burst", "heavy_cc"]),
    ("masha", &["crit_as", "high_hp_tank"]),
    ("mathilda", &["burst_magic"]),
    ("melissa", &["crit_as"]),
    ("minotaur", &["high_regen", "heavy_cc", "high_hp_tank"]),
    ("minsitthar", &["heavy_cc", "crit_as"]),
    ("miya", &["crit_as"]),
    ("moskov", &["crit_as"]),
    ("nana", &["burst_magic", "heavy_cc"]),
    ("natalia", &["phy_burst"]),
    ("natan", &["dps_magic", "crit_as"]),
    ("nolan", &["phy_burst"]),
    ("novaria", &["burst_magic"]),
    ("odette", &["burst_magic"]),
    ("paquito", &["phy_burst"]),
    ("pharsa", &["burst_magic"]),
    ("phoveus", &["high_regen", "high_hp_tank"]),
    ("popol and kupa", &["crit_as", "heavy_cc"]),
    ("rafaela", &["high_regen"]),
    ("roger", &["crit_as", "phy_burst"]),
    ("ruby", &["high_regen", "heavy_cc"]),
    ("saber", &["phy_burst", "heavy_cc"]),
    ("selena", &["burst_magic", "heavy_cc"]),
    ("silvanna", &["dps_magic", "heavy_cc"]),
    ("sun", &["crit_as", "high_regen"]),
    ("suyou", &["phy_burst"]),
    ("terizla", &["phy_burst", "heavy_cc"]),
    ("thamuz", &["high_regen", "crit_as"]),
    ("tigreal", &["high_hp_tank", "heavy_cc"]),
    ("uranus", &["high_regen", "high_hp_tank"]),
    ("vale", &["burst_magic", "heavy_cc"]),
    ("valentina", &["burst_magic"]),
    ("valir", &["dps_magic", "heavy_cc"]),
    ("vexana", &["burst_magic", "heavy_cc"]),
    ("wanwan", &["crit_as"]),
    ("x.borg", &["high_regen", "phy_burst"]),
    ("xavier", &["burst_magic", "heavy_cc"]),
    ("yi sun-shin", &["phy_burst", "crit_as"]),
    ("yin", &["phy_burst", "heavy_cc"]),
    ("yu zhong", &["high_regen", "phy_burst"]),
    ("yve", &["dps_magic"]),
    ("zhask", &["dps_magic"]),
    ("zhuxin", &["dps_magic", "heavy_cc"]),
    ("zilong", &["crit_as"]),
];

fn contains_hero_token(haystack_lower: &str, hero_lower: &str) -> bool {
    let mut start = 0;
    while let Some(idx) = haystack_lower[start..].find(hero_lower) {
        let abs_idx = start + idx;
        let end_idx = abs_idx + hero_lower.len();
        let left_ok = abs_idx == 0
            || !haystack_lower[..abs_idx]
                .chars()
                .next_back()
                .is_some_and(|c| c.is_ascii_alphanumeric());
        let right_ok = end_idx >= haystack_lower.len()
            || !haystack_lower[end_idx..]
                .chars()
                .next()
                .is_some_and(|c| c.is_ascii_alphanumeric());
        if left_ok && right_ok {
            return true;
        }
        start = abs_idx + hero_lower.len();
    }
    false
}

fn title_case_hero(raw: &str) -> String {
    raw.split(' ')
        .map(|part| {
            let mut chars = part.chars();
            match chars.next() {
                Some(first) => first.to_uppercase().collect::<String>() + chars.as_str(),
                None => String::new(),
            }
        })
        .collect::<Vec<_>>()
        .join(" ")
}

fn analyze_mlbb_counter_internal(
    ocr_text: &str,
    manual_tags: &str,
    role: &str,
) -> MlbbAdviceReport {
    let ocr_lower = ocr_text.to_lowercase();
    let mut detected_heroes = Vec::new();
    let mut tag_set: HashSet<String> = HashSet::new();

    if !ocr_lower.trim().is_empty() {
        for &(hero, tags) in MLBB_HERO_TAGS {
            if contains_hero_token(&ocr_lower, hero) {
                detected_heroes.push(title_case_hero(hero));
                for &t in tags {
                    tag_set.insert(t.to_string());
                }
            }
        }
    }

    for raw_tag in manual_tags.split(',') {
        let t = raw_tag.trim().to_lowercase();
        if matches!(
            t.as_str(),
            "high_regen"
                | "burst_magic"
                | "dps_magic"
                | "crit_as"
                | "phy_burst"
                | "heavy_cc"
                | "high_hp_tank"
        ) {
            tag_set.insert(t);
        }
    }

    let role_norm = role.trim().to_lowercase();
    let is_phy_dps = matches!(role_norm.as_str(), "marksman" | "assassin" | "fighter");
    let is_mage = role_norm == "mage";

    let mut items: Vec<MlbbItemAdvice> = Vec::new();
    let mut push_item = |name: &str, reason: &str, priority: u8| {
        if !items.iter().any(|i| i.name == name) {
            items.push(MlbbItemAdvice {
                name: name.to_string(),
                reason: reason.to_string(),
                priority,
            });
        }
    };

    if tag_set.contains("high_regen") {
        if is_mage {
            push_item("Glowing Wand", "Anti-heal & burn HP lawan ber-regen", 1);
        } else if is_phy_dps {
            push_item("Sea Halberd", "Potong heal/shield 50% + bonus damage", 1);
        } else {
            push_item("Dominance Ice", "Potong heal/shield & kurangi attack speed", 1);
        }
    }
    if tag_set.contains("burst_magic") {
        push_item("Athena's Shield", "Tahan burst magic (kurangi 25% magic dmg)", 1);
    }
    if tag_set.contains("dps_magic") {
        push_item("Radiant Armor", "Tahan DPS magic berkelanjutan", 1);
    }
    if tag_set.contains("crit_as") {
        if role_norm == "marksman" {
            push_item("Wind of Nature", "Kebal physical damage 2 detik saat duel", 1);
        } else {
            push_item("Dominance Ice", "Kurangi attack speed DPS/Marksman", 2);
            push_item("Blade Armor", "Pantulkan damage crit & physical basic attack", 2);
        }
    }
    if tag_set.contains("phy_burst") {
        if is_mage {
            push_item("Winter Crown", "Beku kebal serangan burst assassin/fighter", 1);
        } else if role_norm == "marksman" {
            push_item("Wind of Nature", "Aktifkan untuk tahan burst physical", 1);
        } else {
            push_item("Antique Cuirass", "Kurangi physical attack pengebom skill", 1);
        }
    }
    if tag_set.contains("heavy_cc") {
        push_item("Tough Boots", "Kurangi durasi stun/CC sebesar 30%", 2);
    }
    if tag_set.contains("high_hp_tank") {
        if is_mage {
            push_item("Divine Glaive", "Magic penetration tinggi tembus tank", 2);
        } else if is_phy_dps {
            push_item("Demon Hunter Sword", "Tembus HP tebal berdasarkan % HP", 2);
            push_item("Malefic Roar", "Armor penetration tinggi lawan tank", 3);
        }
    }

    items.sort_by_key(|i| i.priority);
    if items.len() > 5 {
        items.truncate(5);
    }
    let mut active_tags: Vec<String> = tag_set.into_iter().collect();
    active_tags.sort();

    MlbbAdviceReport {
        detected_heroes,
        active_tags,
        items,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_oxied_app_nativebridge_OxiedNative_analyzeMlbbCounter(
    mut env: JNIEnv,
    _class: JClass,
    ocr_text: JString,
    manual_tags: JString,
    role: JString,
) -> jstring {
    let ocr: String = env.get_string(&ocr_text).map(|s| s.into()).unwrap_or_default();
    let tags: String = env.get_string(&manual_tags).map(|s| s.into()).unwrap_or_default();
    let role_str: String = env.get_string(&role).map(|s| s.into()).unwrap_or_default();
    let report = analyze_mlbb_counter_internal(&ocr, &tags, &role_str);
    let json = serde_json::to_string(&report)
        .unwrap_or_else(|_| "{\"detected_heroes\":[],\"active_tags\":[],\"items\":[]}".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
