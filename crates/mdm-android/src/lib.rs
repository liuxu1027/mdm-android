use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::runtime::Runtime;
use uuid::Uuid;

use mdm_engine::download::{Destination, Options, Request, State as EngineState};
use mdm_torrent::public_trackers;
use mdm_torrent::{Config as TorrentConfig, Phase as TorrentPhase, Source, Torrents};

mod hls;

uniffi::setup_scaffolding!();

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DownloadKind {
    Http,
    TorrentMagnet,
    TorrentFile,
    Hls,
    Youtube,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DownloadState {
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct DownloadTask {
    pub id: String,
    pub title: String,
    pub source_url: String,
    pub save_path: String,
    pub kind: DownloadKind,
    pub state: DownloadState,
    pub total_bytes: u64,
    pub downloaded_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub upload_speed_bytes_per_sec: u64,
    pub active_connections: u32,
    /// HLS 已拉取的分片数 / 总分片数（其它类型恒为 0）：
    /// 任务行用它显示“已拉取 X/Y 分片”。运行时数据，不进 TaskStore。
    pub completed_segments: u32,
    pub total_segments: u32,
    /// 磁力/种子任务选中的文件索引（None = 全下）：重启、续传、重新下载时带上，
    /// 否则重启后继续会变全下。HTTP/HLS/YouTube 恒为 None。
    pub selected_files: Option<Vec<u32>>,
    pub error_message: Option<String>,
}

/// 磁力/种子里的一个文件：index 是它在 Meta.files 里的原始下标。
/// 填充文件（BEP 47 padding）不显示也不参与选择，但下标不重排，
/// 这样选中的索引直接传给 session.add 不会错位。
#[derive(Debug, Clone, uniffi::Record)]
pub struct MagnetFileInfo {
    pub index: u32,
    pub name: String,
    pub size: u64,
}

/// 磁力/种子元数据：拿文件列表给选择对话框用。
#[derive(Debug, Clone, uniffi::Record)]
pub struct MagnetMetadata {
    pub name: String,
    pub files: Vec<MagnetFileInfo>,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum MdmError {
    #[error("Invalid URL or magnet link: {reason}")]
    InvalidInput { reason: String },
    #[error("Storage error: {reason}")]
    Storage { reason: String },
    #[error("Engine error: {reason}")]
    Engine { reason: String },
    #[error("Task not found: {id}")]
    NotFound { id: String },
}

#[uniffi::export(callback_interface)]
pub trait ProgressListener: Send + Sync {
    fn on_tasks_updated(&self, tasks: Vec<DownloadTask>);
}

type TaskMap = Arc<Mutex<HashMap<String, DownloadTask>>>;
type ListenerSlot = Arc<Mutex<Option<Arc<dyn ProgressListener>>>>;

/// 通知串行锁：快照和回调必须成对串行。否则批量删除时多个线程并发
/// notify，后删的先回调（列表已空），先删的旧快照后回调，又把已删任务
/// 写回界面和数据库；引擎里却没有它，手动再删报 NotFound，重启恢复后
/// 才能删。锁内取快照保证每次回调看到的都是最新列表、顺序单调。
/// 回调（Kotlin onTasksUpdated）只做发布/存库/通知，不回调用引擎的
/// notify 路径，不会自锁。
static NOTIFY_LOCK: Mutex<()> = Mutex::new(());

fn notify_all(tasks: &TaskMap, listener: &ListenerSlot) {
    let _guard = NOTIFY_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let snapshot = tasks
        .lock()
        .map(|map| map.values().cloned().collect::<Vec<_>>())
        .unwrap_or_default();
    let cb = listener.lock().ok().and_then(|guard| guard.clone());
    if let Some(cb) = cb {
        cb.on_tasks_updated(snapshot);
    }
}

fn update_task(
    tasks: &TaskMap,
    listener: &ListenerSlot,
    id: &str,
    f: impl FnOnce(&mut DownloadTask),
) {
    let mut changed = false;
    if let Ok(mut map) = tasks.lock() {
        if let Some(task) = map.get_mut(id) {
            f(task);
            changed = true;
        }
    }
    if changed {
        notify_all(tasks, listener);
    }
}

fn fail_task(tasks: &TaskMap, listener: &ListenerSlot, id: &str, reason: String) {
    update_task(tasks, listener, id, |t| {
        t.state = DownloadState::Failed;
        t.error_message = Some(reason);
        t.speed_bytes_per_sec = 0;
    });
}

/// 上游把 401/403/404/410 报成 "server answered 403 Forbidden" 之类的文本；
/// 这组状态码按上游 wants_new_address() 的分类就是“地址过期了，重试也没用，
/// 要个新地址”。直接显示成过期提示，而不是原样贴 HTTP 状态。
/// HLS 的过期错误已经是这句提示了，原样返回。
fn expired_link_message(reason: &str) -> String {
    if reason == hls::ERR_LINK_EXPIRED {
        return reason.to_string();
    }
    for code in ["401", "403", "404", "410"] {
        if reason.contains(&format!("server answered {code}"))
            || reason.contains(&format!("HTTP {code}"))
        {
            return hls::ERR_LINK_EXPIRED.to_string();
        }
    }
    reason.to_string()
}

struct TaskSlot {
    active: Arc<AtomicUsize>,
}

impl Drop for TaskSlot {
    fn drop(&mut self) {
        self.active.fetch_sub(1, Ordering::SeqCst);
    }
}

async fn acquire_task_slot(
    tasks: &TaskMap,
    listener: &ListenerSlot,
    id: &str,
    maximum: &AtomicUsize,
    active: &Arc<AtomicUsize>,
    planned: &Mutex<HashSet<String>>,
) -> Option<TaskSlot> {
    loop {
        let queued = tasks
            .lock()
            .ok()
            .and_then(|map| map.get(id).map(|task| task.state == DownloadState::Queued))
            .unwrap_or(false);
        if !queued {
            return None;
        }
        // 计划队列：任务虽是 Queued，但被扣住不抢并发位，
        // 等队列页点“开始队列”（start_planned_queue / start_planned_task）放行。
        let held = planned
            .lock()
            .map(|set| set.contains(id))
            .unwrap_or(false);
        if held {
            tokio::time::sleep(Duration::from_millis(200)).await;
            continue;
        }
        let limit = maximum.load(Ordering::SeqCst);
        let current = active.load(Ordering::SeqCst);
        if current < limit
            && active
                .compare_exchange(current, current + 1, Ordering::SeqCst, Ordering::SeqCst)
                .is_ok()
        {
            let started = tasks
                .lock()
                .ok()
                .and_then(|mut map| {
                    map.get_mut(id).map(|task| {
                        if task.state == DownloadState::Queued {
                            task.state = DownloadState::Downloading;
                            true
                        } else {
                            false
                        }
                    })
                })
                .unwrap_or(false);
            if started {
                notify_all(tasks, listener);
                return Some(TaskSlot {
                    active: Arc::clone(active),
                });
            }
            active.fetch_sub(1, Ordering::SeqCst);
            return None;
        }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
}

/// 磁力任务轮询循环的存活标记：resume_task 靠它判断“有没有循环在跑、
/// 能接住 Queued 状态”。循环结束（完成/失败/任务删除/统计出错）时析构摘掉。
struct TorrentLoopGuard {
    loops: Arc<Mutex<HashSet<String>>>,
    id: String,
}

impl Drop for TorrentLoopGuard {
    fn drop(&mut self) {
        if let Ok(mut set) = self.loops.lock() {
            set.remove(&self.id);
        }
    }
}

/// 内置公共 tracker（取自 ngosang/trackerslist 的 best 列表，2026-12-22 核对）：
/// 很多磁力只带 UDP tracker 或干脆不带，找 peer 全靠 DHT。手机在 TUN 代理下
/// UDP（DHT/UDP tracker/uTP）常被吞，只剩 HTTP tracker + TCP peer 能通，
/// 所以这里 HTTP/HTTPS 和 UDP 混着给：代理开着靠 HTTP 的，关了 UDP 的也帮忙。
/// 私有种子（private flag）由上游 add_to 自动跳过，不往公共 tracker 报。
const PUBLIC_TRACKERS: &[&str] = &[
    "http://tracker.dler.com:6969/announce",
    "http://tracker.dler.org:6969/announce",
    "https://tracker.aburaya.live:443/announce",
    "https://track3r.site:443/announce",
    "https://t1.hloli.org:443/announce",
    "http://tracker.edkj.club:6969/announce",
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://open.demonii.com:1337/announce",
    "udp://tracker.qu.ax:6969/announce",
];

fn public_tracker_list() -> Vec<String> {
    PUBLIC_TRACKERS.iter().map(|t| t.to_string()).collect()
}

/// 给磁力链接补上内置公共 tracker（已有的不重复加），取元数据阶段就能用上。
fn magnet_with_public_trackers(uri: &str) -> String {
    let mut out = uri.trim().to_string();
    for tracker in PUBLIC_TRACKERS {
        let encoded: String =
            url::form_urlencoded::byte_serialize(tracker.as_bytes()).collect();
        if out.contains(&encoded) || out.contains(tracker) {
            continue;
        }
        out.push_str(if out.contains('?') { "&tr=" } else { "?tr=" });
        out.push_str(&encoded);
    }
    out
}

/// Lazily start the shared BitTorrent session (or return the running one).
async fn get_torrent_session(
    slot: &Arc<tokio::sync::Mutex<Option<Arc<Torrents>>>>,
    download_dir: &PathBuf,
    tasks: &TaskMap,
    hashes: &Arc<Mutex<HashMap<String, String>>>,
) -> Result<Arc<Torrents>, String> {
    let mut guard = slot.lock().await;
    if let Some(session) = guard.as_ref() {
        return Ok(Arc::clone(session));
    }
    let state_dir = download_dir.join(".torrent-state");
    let mut cfg = TorrentConfig::new(state_dir);
    // The app's download folder is app-owned: no need for the desktop's
    // authorized-handle storage model; plain filesystem storage is fine.
    cfg.require_authorization = false;
    // No multicast permission on Android: UPnP/LSD discovery stays off.
    // DHT + trackers are enough for most torrents.
    cfg.upnp = false;
    cfg.lsd = false;
    // Torrents::start 本身没有超时；它在手机上可能一直卡住（监听/DHT 初始化），
    // 必须加超时，否则任务永远停在“等待开始”，连失败信息都没有。
    log::info!("正在启动 BT 会话…");
    let session = tokio::time::timeout(Duration::from_secs(30), Torrents::start(cfg))
        .await
        .map_err(|_| "启动 BT 会话超时（30 秒）".to_string())?
        .map_err(|e| format!("启动 BT 会话失败: {e}"))?;
    log::info!("BT 会话已启动");
    let session = Arc::new(session);
    *guard = Some(Arc::clone(&session));
    // 会话刚建好就对账一次：清掉以前删除失败攒下的孤儿 torrent。
    reconcile_torrent_orphans(&session, tasks, hashes).await;
    // 再对一轮已完成的：文件已经不在的已完成 torrent 也摘掉，否则会话恢复它时会重新下载。
    reconcile_completed_torrents(&session, tasks).await;
    Ok(session)
}

/// 会话刚建好时对账：把会话里有、但任务列表里没有的 torrent 清掉。
/// 这些是以前删除失败攒下的孤儿（删任务时只清了 TaskStore/UI，没清会话）。
/// 有任何一个已列出任务的 hash 解析不出来时跳过整轮对账，避免误删。
async fn reconcile_torrent_orphans(
    session: &Arc<Torrents>,
    tasks: &TaskMap,
    hashes: &Arc<Mutex<HashMap<String, String>>>,
) {
    let mut known: HashSet<String> = HashSet::new();
    if let Ok(map) = hashes.lock() {
        known.extend(map.values().map(|h| h.to_ascii_lowercase()));
    }
    let mut underivable = false;
    if let Ok(map) = tasks.lock() {
        for task in map.values() {
            let hash_opt = match task.kind {
                DownloadKind::TorrentMagnet => magnet_info_hash(&task.source_url),
                DownloadKind::TorrentFile => torrent_file_info_hash(&task.source_url),
                _ => continue,
            };
            match hash_opt {
                Some(h) => {
                    known.insert(h);
                }
                None => {
                    underivable = true;
                }
            }
        }
    }
    if underivable {
        log::warn!("[BT] 对账跳过：有已列出任务的 info-hash 解析不出来，怕误删孤儿");
        return;
    }
    for hash in session.hashes() {
        if !known.contains(&hash.to_ascii_lowercase()) {
            log::info!("[BT] 对账：清掉孤儿 torrent {hash}");
            if let Err(e) = session.remove(&hash, false).await {
                log::warn!("[BT] 对账清理 {hash} 失败: {e}");
            }
        }
    }
}

/// 会话刚建好时对账（之二）：已完成的 torrent 任务，如果下载内容已经不在了
/// （用户在外面删了文件），就把 torrent 从会话里摘掉——不然会话恢复它时会
/// 发现缺片，悄悄重新下载，列表里却还是"已完成"。
/// 只处理能明确对应到"已完成任务"的 hash；hash 解析不出来的任务跳过（不动），
/// 不像孤儿对账那样整轮跳过。文件还在的已完成任务不动（继续做种）。
async fn reconcile_completed_torrents(session: &Arc<Torrents>, tasks: &TaskMap) {
    let session_hashes: HashSet<String> = session
        .hashes()
        .iter()
        .map(|h| h.to_ascii_lowercase())
        .collect();
    if session_hashes.is_empty() {
        return;
    }
    // 锁里只收集要摘掉的 (任务 id, hash)，不 await：std::sync::MutexGuard
    // 不是 Send，拿着它跨 await 会让整个 future 无法 spawn（构建 #158 失败）。
    let to_remove: Vec<(String, String)> = if let Ok(map) = tasks.lock() {
        map.values()
            .filter(|task| task.state == DownloadState::Completed)
            .filter_map(|task| {
                let hash = match task.kind {
                    DownloadKind::TorrentMagnet => magnet_info_hash(&task.source_url),
                    DownloadKind::TorrentFile => torrent_file_info_hash(&task.source_url),
                    _ => return None,
                }?;
                if !session_hashes.contains(&hash.to_ascii_lowercase()) {
                    return None;
                }
                if std::path::Path::new(&task.save_path).exists() {
                    return None;
                }
                Some((task.id.clone(), hash))
            })
            .collect()
    } else {
        Vec::new()
    };
    // 锁已释放，再逐个 await 摘掉。
    for (id, hash) in to_remove {
        log::info!(
            "[BT] 对账：已完成任务 {id} 的文件已不在，摘掉会话里的 torrent {hash}"
        );
        if let Err(e) = session.remove(&hash, false).await {
            log::warn!("[BT] 对账摘掉 {hash} 失败: {e}");
        }
    }
}

/// 从 magnet 链接里取 info-hash（小写 hex）。btih: 可能是 40 位 hex 或 32 位 base32。
fn magnet_info_hash(uri: &str) -> Option<String> {
    // 第一段是 "magnet:?xt=urn:btih:..."，先把 "magnet:?" 去掉再按 & 切。
    let query = uri.strip_prefix("magnet:?").unwrap_or(uri);
    let xt = query
        .split('&')
        .find_map(|part| part.strip_prefix("xt=urn:btih:"))?;
    let xt = xt.trim();
    if xt.len() == 40 && xt.chars().all(|c| c.is_ascii_hexdigit()) {
        return Some(xt.to_ascii_lowercase());
    }
    if xt.len() == 32 {
        let bytes = decode_base32(xt)?;
        if bytes.len() == 20 {
            return Some(bytes.iter().map(|b| format!("{b:02x}")).collect());
        }
    }
    None
}

/// RFC 4648 base32 解码（只认大写字母表；magnet 的 btih base32 是 32 字符 = 20 字节）。
fn decode_base32(s: &str) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(20);
    let mut buf: u64 = 0;
    let mut bits: u32 = 0;
    for c in s.chars() {
        let v = match c {
            'A'..='Z' => c as u64 - 'A' as u64,
            '2'..='7' => c as u64 - '2' as u64 + 26,
            _ => return None,
        };
        buf = (buf << 5) | v;
        bits += 5;
        if bits >= 8 {
            bits -= 8;
            out.push((buf >> bits) as u8);
        }
    }
    if bits >= 5 || (buf & ((1u64 << bits) - 1)) != 0 {
        return None;
    }
    Some(out)
}

/// 从 .torrent 文件里取 info-hash：用上游 magnet_link 做本地解析，不用联网。
fn torrent_file_info_hash(path: &str) -> Option<String> {
    let bytes = std::fs::read(path).ok()?;
    let link = mdm_torrent::magnet_link(&bytes)?;
    magnet_info_hash(&link)
}

/// m3u8 出错自动重试的设置（对标 1DM 的重试设置）。
#[derive(Clone, Copy)]
struct RetrySettings {
    enabled: bool,
    max_attempts: u32, // 重试次数，0 = 无限
    delay_secs: u64,   // 每次重试前的等待秒数
    always: bool,      // 即使 0 字节失败（链接失效等）也重试
}

impl Default for RetrySettings {
    fn default() -> Self {
        Self {
            enabled: true,
            max_attempts: 999999,
            delay_secs: 5,
            always: false,
        }
    }
}

/// 文件名去重：目标文件已存在时，在扩展名前加 4 个随机小写字母
/// （比如 index.ts → index_kxqd.ts），避免后下的把先下完的顶掉。
/// 随机字母来自 UUID，不用再加依赖。
fn unique_path(dir: &Path, name: &str) -> PathBuf {
    let mut path = dir.join(name);
    if !path.exists() {
        return path;
    }
    let (stem, ext) = match name.rsplit_once('.') {
        Some((s, e)) if !s.is_empty() => (s.to_string(), format!(".{e}")),
        _ => (name.to_string(), String::new()),
    };
    loop {
        let letters: String = Uuid::new_v4()
            .as_bytes()
            .iter()
            .take(4)
            .map(|b| (b'a' + (b % 26)) as char)
            .collect();
        path = dir.join(format!("{stem}_{letters}{ext}"));
        if !path.exists() {
            return path;
        }
    }
}

/// 清理文件名：过滤路径分隔符、控制字符、FAT32/exFAT 非法字符及 `.` / `..`，防止路径穿越。
fn sanitize_filename(raw: &str) -> Option<String> {
    let without_fragment = raw.split('#').next().unwrap_or(raw);
    let cleaned: String = without_fragment
        .chars()
        .filter(|c| {
            !c.is_control()
                && !matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|')
        })
        .collect();
    let cleaned = cleaned.trim().trim_matches('.').trim().to_string();
    if cleaned.is_empty() || cleaned == "." || cleaned == ".." {
        None
    } else {
        Some(cleaned)
    }
}

/// 用户填的文件名：去掉路径分隔符及非法字符（否则会跑出下载目录），空的按 None 处理。
fn clean_filename(filename: Option<String>) -> Option<String> {
    filename.and_then(|f| sanitize_filename(&f))
}

#[derive(uniffi::Object)]
pub struct DownloadEngine {
    runtime: Runtime,
    download_dir: PathBuf,
    tasks: TaskMap,
    listener: ListenerSlot,
    http_handles: Arc<Mutex<HashMap<String, Arc<mdm_engine::download::Download>>>>,
    torrent_hashes: Arc<Mutex<HashMap<String, String>>>,
    /// 正在跑轮询循环的磁力任务 id（见 TorrentLoopGuard）：resume_task 靠它
    /// 判断“有没有循环在跑、能接住 Queued 状态”。
    torrent_loops: Arc<Mutex<HashSet<String>>>,
    hls_cancels: Arc<Mutex<HashMap<String, Arc<AtomicBool>>>>,
    run_tokens: Arc<Mutex<HashMap<String, u64>>>,
    next_run_token: Arc<AtomicU64>,
    torrents: Arc<tokio::sync::Mutex<Option<Arc<Torrents>>>>,
    default_connections: Arc<Mutex<u32>>,
    speed_limit_bps: Arc<Mutex<u64>>,
    upload_limit_bps: Arc<Mutex<u64>>,
    retry_settings: Arc<Mutex<RetrySettings>>,
    remove_ads: Arc<Mutex<bool>>,
    hls_parallel_segments: Arc<Mutex<u32>>,
    max_concurrent_tasks: Arc<AtomicUsize>,
    active_tasks: Arc<AtomicUsize>,
    /// 计划队列里被扣住的任务 id：状态是 Queued，但不抢并发位，
    /// 等 start_planned_queue / start_planned_task 放行后才按并发上限依次启动。
    /// 只存内存：进程重启后 Queued 一律恢复成 Paused（restore_task），
    /// 计划标记随之失效，用户点“继续”即可，不会丢任务。
    planned_tasks: Arc<Mutex<HashSet<String>>>,
}

#[uniffi::export]
impl DownloadEngine {
    #[uniffi::constructor]
    pub fn new(download_dir: String) -> Result<Arc<Self>, MdmError> {
        android_logger::init_once(
            android_logger::Config::default().with_max_level(log::LevelFilter::Info),
        );

        let dir = PathBuf::from(&download_dir);
        std::fs::create_dir_all(&dir).map_err(|e| MdmError::Storage {
            reason: e.to_string(),
        })?;

        let runtime = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .build()
            .map_err(|e| MdmError::Engine {
                reason: e.to_string(),
            })?;

        Ok(Arc::new(Self {
            runtime,
            download_dir: dir,
            tasks: Arc::new(Mutex::new(HashMap::new())),
            listener: Arc::new(Mutex::new(None)),
            http_handles: Arc::new(Mutex::new(HashMap::new())),
            torrent_hashes: Arc::new(Mutex::new(HashMap::new())),
            torrent_loops: Arc::new(Mutex::new(HashSet::new())),
            hls_cancels: Arc::new(Mutex::new(HashMap::new())),
            run_tokens: Arc::new(Mutex::new(HashMap::new())),
            next_run_token: Arc::new(AtomicU64::new(1)),
            torrents: Arc::new(tokio::sync::Mutex::new(None)),
            default_connections: Arc::new(Mutex::new(8)),
            speed_limit_bps: Arc::new(Mutex::new(0)),
            upload_limit_bps: Arc::new(Mutex::new(0)),
            retry_settings: Arc::new(Mutex::new(RetrySettings::default())),
            remove_ads: Arc::new(Mutex::new(false)),
            hls_parallel_segments: Arc::new(Mutex::new(8)),
            max_concurrent_tasks: Arc::new(AtomicUsize::new(3)),
            active_tasks: Arc::new(AtomicUsize::new(0)),
            planned_tasks: Arc::new(Mutex::new(HashSet::new())),
        }))
    }

    pub fn set_listener(&self, listener: Option<Box<dyn ProgressListener>>) {
        if let Ok(mut guard) = self.listener.lock() {
            *guard = listener.map(Arc::from);
        }
        notify_all(&self.tasks, &self.listener);
    }

    /// New HTTP downloads use this many connections when the caller passes 0.
    pub fn set_default_connections(&self, connections: u32) {
        if let Ok(mut guard) = self.default_connections.lock() {
            *guard = connections.clamp(1, 32);
        }
    }

    /// Global speed limit in bytes/s for every download, 0 = unlimited.
    /// Applies to running HTTP downloads at once; torrents pick it up on next start.
    pub fn set_speed_limit_bps(&self, bps: u64) {
        if let Ok(mut guard) = self.speed_limit_bps.lock() {
            *guard = bps;
        }
        let limit = if bps == 0 { None } else { Some(bps) };
        if let Ok(handles) = self.http_handles.lock() {
            for dl in handles.values() {
                dl.set_speed_limit(limit);
            }
        }
        let slot = Arc::clone(&self.torrents);
        self.runtime.spawn(async move {
            let guard = slot.lock().await;
            if let Some(session) = guard.as_ref() {
                session.set_download_limit(limit);
            }
        });
    }

    /// Global upload limit in bytes/s for torrents (seeding), 0 = unlimited.
    /// Applies to the running BT session at once; also applied when a torrent starts.
    pub fn set_upload_limit_bps(&self, bps: u64) {
        if let Ok(mut guard) = self.upload_limit_bps.lock() {
            *guard = bps;
        }
        let limit = if bps == 0 { None } else { Some(bps) };
        let slot = Arc::clone(&self.torrents);
        self.runtime.spawn(async move {
            let guard = slot.lock().await;
            if let Some(session) = guard.as_ref() {
                session.set_upload_limit(limit);
            }
        });
    }

    /// m3u8 出错自动重试设置：enabled 开关；max_attempts 重试次数，0 = 无限；
    /// delay_secs 每次重试前的等待秒数；always 为 false 时，还没下到任何字节
    /// 就失败的（链接失效、地址不对）不重试。正在下载的任务下次重试时生效。
    pub fn set_retry_settings(
        &self,
        enabled: bool,
        max_attempts: u32,
        delay_secs: u64,
        always: bool,
    ) {
        if let Ok(mut guard) = self.retry_settings.lock() {
            *guard = RetrySettings {
                enabled,
                max_attempts,
                delay_secs,
                always,
            };
        }
    }

    /// m3u8 去广告：下载时同一列表拉两次，两次不一样的分片就是动态插进去
    /// 的广告，跳过不下。默认关。正在下载的任务下次开始时生效。
    pub fn set_remove_ads(&self, enabled: bool) {
        if let Ok(mut guard) = self.remove_ads.lock() {
            *guard = enabled;
        }
    }

    /// m3u8 同时下载的分片数（默认 8，设置里可改 4-16）。正在下载的任务
    /// 下次开始时生效。
    pub fn set_hls_parallel_segments(&self, value: u32) {
        if let Ok(mut guard) = self.hls_parallel_segments.lock() {
            *guard = value.clamp(1, 32);
        }
    }

    /// Maximum number of native downloads allowed to start at once; zero pauses admission.
    pub fn set_max_concurrent_tasks(&self, value: u32) {
        self.max_concurrent_tasks
            .store(value.min(8) as usize, Ordering::SeqCst);
    }

    /// 放行整个计划队列：被扣住的任务变回普通 Queued，
    /// acquire_task_slot 的轮询会在 200ms 内接住，按并发上限依次启动。
    pub fn start_planned_queue(&self) {
        if let Ok(mut set) = self.planned_tasks.lock() {
            set.clear();
        }
    }

    /// 只放行计划队列里的一个任务，其余继续扣住。
    pub fn start_planned_task(&self, id: String) {
        if let Ok(mut set) = self.planned_tasks.lock() {
            set.remove(&id);
        }
    }

    pub fn add_http_download(
        &self,
        url: String,
        filename: Option<String>,
        connections: u32,
        referer: Option<String>,
        planned: bool,
    ) -> Result<String, MdmError> {
        let parsed = url::Url::parse(&url).map_err(|_| MdmError::InvalidInput {
            reason: "无效的 URL".into(),
        })?;
        match parsed.scheme() {
            "http" | "https" | "ftp" | "ftps" | "ftpes" => {}
            other => {
                return Err(MdmError::InvalidInput {
                    reason: format!("不支持的协议: {other}"),
                });
            }
        }

        let id = Uuid::new_v4().to_string();
        let resolved_name = clean_filename(filename).unwrap_or_else(|| {
            let raw = url
                .split('/')
                .last()
                .filter(|s| !s.is_empty())
                .unwrap_or("download.bin")
                .split('?')
                .next()
                .unwrap_or("download.bin");
            sanitize_filename(raw).unwrap_or_else(|| "download.bin".to_string())
        });
        // 同名文件已存在时加随机字母，避免后下的把先下完的顶掉。
        let save_path = unique_path(&self.download_dir, &resolved_name);
        let display_name = save_path
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| resolved_name.clone());

        let conns = if connections == 0 {
            self.default_connections.lock().map(|g| *g).unwrap_or(8)
        } else {
            connections
        };

        let task = DownloadTask {
            id: id.clone(),
            title: display_name,
            source_url: url.clone(),
            save_path: save_path.to_string_lossy().to_string(),
            kind: DownloadKind::Http,
            state: DownloadState::Queued,
            total_bytes: 0,
            downloaded_bytes: 0,
            speed_bytes_per_sec: 0,
            upload_speed_bytes_per_sec: 0,
            active_connections: conns.clamp(1, 32),
            completed_segments: 0,
            total_segments: 0,
            selected_files: None,
            error_message: None,
        };

        self.mark_planned(&id, planned);
        self.insert_task(task);
        log::info!(
            "[HTTP] 添加任务: {} -> {:?} (连接数 {})",
            resolved_name,
            save_path,
            conns
        );
        self.run_http(id.clone(), parsed, save_path, conns, false, 0, referer);

        Ok(id)
    }

    /// 下载 m3u8 视频：解析播放列表，分片下载并合并成一个 .ts 文件。
    pub fn add_hls_download(
        &self,
        url: String,
        filename: Option<String>,
        referer: Option<String>,
        planned: bool,
    ) -> Result<String, MdmError> {
        let parsed = url::Url::parse(&url).map_err(|_| MdmError::InvalidInput {
            reason: "无效的 URL".into(),
        })?;
        match parsed.scheme() {
            "http" | "https" => {}
            other => {
                return Err(MdmError::InvalidInput {
                    reason: format!("不支持的协议: {other}"),
                });
            }
        }

        let id = Uuid::new_v4().to_string();
        let base_name = clean_filename(filename).unwrap_or_else(|| {
            let raw = url
                .split('/')
                .last()
                .filter(|s| !s.is_empty())
                .unwrap_or("video")
                .split('?')
                .next()
                .unwrap_or("video");
            sanitize_filename(raw).unwrap_or_else(|| "video".to_string())
        });
        // 输出一定是 .ts（分片是 MPEG-TS 容器）；去掉原扩展名再加 .ts。
        let stem = base_name
            .rsplit_once('.')
            .map(|(s, _)| s)
            .unwrap_or(&base_name);
        let resolved_name = format!("{stem}.ts");
        // 同名文件已存在时加随机字母，避免后下的把先下完的顶掉。
        let save_path = unique_path(&self.download_dir, &resolved_name);
        let display_name = save_path
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| resolved_name.clone());

        let task = DownloadTask {
            id: id.clone(),
            title: display_name,
            source_url: url.clone(),
            save_path: save_path.to_string_lossy().to_string(),
            kind: DownloadKind::Hls,
            state: DownloadState::Queued,
            total_bytes: 0,
            downloaded_bytes: 0,
            speed_bytes_per_sec: 0,
            upload_speed_bytes_per_sec: 0,
            active_connections: 0,
            completed_segments: 0,
            total_segments: 0,
            selected_files: None,
            error_message: None,
        };

        self.mark_planned(&id, planned);
        self.insert_task(task);
        log::info!("[HLS] 添加任务: {} -> {:?}", resolved_name, save_path);
        self.run_hls(id.clone(), parsed, save_path, referer);

        Ok(id)
    }

    /// 取磁力元数据（文件列表）：只拿列表不开始下载，给文件选择对话框用。
    /// 120 秒内拿不到（无 peer、DHT 慢）就报错，调用方回退到“全下”，不要卡住。
    /// 注意是同步阻塞调用（里面用了 block_on），只在 Kotlin 的 IO 线程上调，
    /// 不要在运行时 worker 线程上调。
    pub fn fetch_magnet_metadata(&self, magnet_uri: String) -> Result<MagnetMetadata, MdmError> {
        let src = Source::magnet(&magnet_uri).ok_or_else(|| MdmError::InvalidInput {
            reason: "Magnet link must start with magnet:?".into(),
        })?;
        let slot = Arc::clone(&self.torrents);
        let download_dir = self.download_dir.clone();
        let tasks = Arc::clone(&self.tasks);
        let hashes = Arc::clone(&self.torrent_hashes);
        self.runtime.block_on(async move {
            let session = get_torrent_session(&slot, &download_dir, &tasks, &hashes)
                .await
                .map_err(|e| MdmError::Engine { reason: e })?;
            Self::metadata_file_list(&session, &src).await
        })
    }

    /// 取 .torrent 文件的元数据（文件列表）：元数据就在文件里，直接解析，
    /// 不用等 DHT 找 peer；选完文件马上就能弹列表。
    /// 注意是同步阻塞调用（里面用了 block_on），只在 Kotlin 的 IO 线程上调，
    /// 不要在运行时 worker 线程上调。
    pub fn fetch_torrent_file_metadata(
        &self,
        torrent_path: String,
    ) -> Result<MagnetMetadata, MdmError> {
        let bytes = std::fs::read(&torrent_path).map_err(|_| MdmError::Storage {
            reason: format!("Torrent file not found: {torrent_path}"),
        })?;
        let src = Source::File(bytes);
        let slot = Arc::clone(&self.torrents);
        let download_dir = self.download_dir.clone();
        let tasks = Arc::clone(&self.tasks);
        let hashes = Arc::clone(&self.torrent_hashes);
        self.runtime.block_on(async move {
            let session = get_torrent_session(&slot, &download_dir, &tasks, &hashes)
                .await
                .map_err(|e| MdmError::Engine { reason: e })?;
            Self::metadata_file_list(&session, &src).await
        })
    }

    pub fn add_magnet_download(&self, magnet_uri: String) -> Result<String, MdmError> {
        self.add_magnet_download_with_files(magnet_uri, vec![], false)
    }

    /// 加磁力下载（带选中文件索引）：files 为空 = 全下。
    /// 选中列表存在任务里，重启、续传、重新下载时带上，否则会变全下。
    pub fn add_magnet_download_with_files(
        &self,
        magnet_uri: String,
        files: Vec<u32>,
        planned: bool,
    ) -> Result<String, MdmError> {
        let src = Source::magnet(&magnet_uri).ok_or_else(|| MdmError::InvalidInput {
            reason: "Magnet link must start with magnet:?".into(),
        })?;

        let id = Uuid::new_v4().to_string();
        let display_name = extract_magnet_dn(&magnet_uri)
            .and_then(|n| sanitize_filename(&n))
            .unwrap_or_else(|| "Magnet Torrent".into());
        let save_path = self.download_dir.join(&display_name);
        let selected_files: Option<Vec<u32>> =
            if files.is_empty() { None } else { Some(files) };

        let task = DownloadTask {
            id: id.clone(),
            title: display_name.clone(),
            source_url: magnet_uri.clone(),
            save_path: save_path.to_string_lossy().to_string(),
            kind: DownloadKind::TorrentMagnet,
            state: DownloadState::Queued,
            total_bytes: 0,
            downloaded_bytes: 0,
            speed_bytes_per_sec: 0,
            upload_speed_bytes_per_sec: 0,
            active_connections: 0,
            completed_segments: 0,
            total_segments: 0,
            selected_files: selected_files.clone(),
            error_message: None,
        };

        self.mark_planned(&id, planned);
        self.insert_task(task);
        log::info!("[BT] 添加磁力任务: {}", display_name);
        self.run_torrent(id.clone(), src, selected_files);

        Ok(id)
    }

    pub fn add_torrent_file(&self, torrent_path: String) -> Result<String, MdmError> {
        self.add_torrent_file_with_files(torrent_path, vec![], false)
    }

    /// 加 .torrent 文件下载（带选中文件索引）：files 为空 = 全下。
    /// 选中列表存在任务里，重启、续传、重新下载时带上，否则会变全下。
    pub fn add_torrent_file_with_files(
        &self,
        torrent_path: String,
        files: Vec<u32>,
        planned: bool,
    ) -> Result<String, MdmError> {
        let path = PathBuf::from(&torrent_path);
        let bytes = std::fs::read(&path).map_err(|_| MdmError::Storage {
            reason: format!("Torrent file not found: {torrent_path}"),
        })?;

        let id = Uuid::new_v4().to_string();
        let title = path
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("torrent")
            .to_string();
        let selected_files: Option<Vec<u32>> =
            if files.is_empty() { None } else { Some(files) };

        let task = DownloadTask {
            id: id.clone(),
            title,
            source_url: torrent_path.clone(),
            save_path: self.download_dir.to_string_lossy().to_string(),
            kind: DownloadKind::TorrentFile,
            state: DownloadState::Queued,
            total_bytes: 0,
            downloaded_bytes: 0,
            speed_bytes_per_sec: 0,
            upload_speed_bytes_per_sec: 0,
            active_connections: 0,
            completed_segments: 0,
            total_segments: 0,
            selected_files: selected_files.clone(),
            error_message: None,
        };

        self.mark_planned(&id, planned);
        self.insert_task(task);
        self.run_torrent(id.clone(), Source::File(bytes), selected_files);

        Ok(id)
    }

    /// 取已有磁力/种子任务的文件列表（任务详情里改选文件用）：
    /// 会话里已有这个 torrent 就直接读它的文件表；还没有（暂停中重启后、
    /// 还在取元数据）就按原链接取元数据。同步阻塞，只在 IO 线程调。
    pub fn fetch_task_files(&self, id: String) -> Result<MagnetMetadata, MdmError> {
        let task = self
            .tasks
            .lock()
            .map(|map| map.get(&id).cloned())
            .unwrap_or(None)
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;
        let src = match task.kind {
            DownloadKind::TorrentMagnet => Source::magnet(&task.source_url).ok_or_else(|| {
                MdmError::InvalidInput {
                    reason: "磁力链接无效".into(),
                }
            })?,
            DownloadKind::TorrentFile => {
                let bytes = std::fs::read(&task.source_url).map_err(|_| MdmError::Storage {
                    reason: format!("Torrent file not found: {}", task.source_url),
                })?;
                Source::File(bytes)
            }
            _ => {
                return Err(MdmError::InvalidInput {
                    reason: "只有磁力/种子任务能选文件".into(),
                })
            }
        };
        let hash = self
            .torrent_hashes
            .lock()
            .map(|map| map.get(&id).cloned())
            .unwrap_or(None)
            .or_else(|| magnet_info_hash(&task.source_url))
            .or_else(|| torrent_file_info_hash(&task.source_url));
        let slot = Arc::clone(&self.torrents);
        let download_dir = self.download_dir.clone();
        let tasks = Arc::clone(&self.tasks);
        let hashes = Arc::clone(&self.torrent_hashes);
        let title = task.title.clone();
        self.runtime.block_on(async move {
            let session = get_torrent_session(&slot, &download_dir, &tasks, &hashes)
                .await
                .map_err(|e| MdmError::Engine { reason: e })?;
            if let Some(hash) = &hash {
                if let Some((files, _chosen, _piece)) = session.files(hash) {
                    return Ok(MagnetMetadata {
                        name: title,
                        files: files
                            .iter()
                            .enumerate()
                            .filter(|(_, f)| !f.padding)
                            .map(|(i, f)| MagnetFileInfo {
                                index: i as u32,
                                name: f.path.to_string_lossy().to_string(),
                                size: f.size,
                            })
                            .collect(),
                    });
                }
            }
            Self::metadata_file_list(&session, &src).await
        })
    }

    /// 改已有磁力/种子任务的选中文件：任务开始后也能改，不用重建任务。
    /// 选中列表先存进任务（notify 落盘，重启/续传都带上）；正在跑的任务
    /// 由轮询循环在 1 秒内调 session.choose 应用到会话，未勾的停下、
    /// 新勾的接着下。已完成/失败的任务改选后重新加入会话继续下新勾的文件。
    pub fn update_torrent_files(&self, id: String, files: Vec<u32>) -> Result<(), MdmError> {
        if files.is_empty() {
            return Err(MdmError::InvalidInput {
                reason: "至少选一个文件".into(),
            });
        }
        let task = self
            .tasks
            .lock()
            .map(|map| map.get(&id).cloned())
            .unwrap_or(None)
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;
        if !matches!(
            task.kind,
            DownloadKind::TorrentMagnet | DownloadKind::TorrentFile
        ) {
            return Err(MdmError::InvalidInput {
                reason: "只有磁力/种子任务能选文件".into(),
            });
        }
        let mut sorted = files;
        sorted.sort_unstable();
        sorted.dedup();
        update_task(&self.tasks, &self.listener, &id, |t| {
            t.selected_files = Some(sorted.clone());
        });
        // 轮询循环还活着：它会读到新选中列表并 choose 应用，不用在这里等。
        let loop_alive = self
            .torrent_loops
            .lock()
            .map(|set| set.contains(&id))
            .unwrap_or(false);
        if loop_alive {
            return Ok(());
        }
        // 循环不在（已完成被摘出会话 / 失败 / 重启后暂停）：按原链接重新
        // 加入会话带上新选中列表。暂停中的不自动开下，只存选中列表，
        // 用户点继续时 resume_task 会带上。
        if matches!(task.state, DownloadState::Completed | DownloadState::Failed) {
            let src_opt = match task.kind {
                DownloadKind::TorrentMagnet => Source::magnet(&task.source_url),
                DownloadKind::TorrentFile => {
                    std::fs::read(&task.source_url).ok().map(Source::File)
                }
                _ => None,
            };
            if let Some(src) = src_opt {
                self.update_state(&id, DownloadState::Queued)?;
                self.run_torrent(id, src, Some(sorted));
            }
        }
        Ok(())
    }

    pub fn pause_task(&self, id: String) -> Result<(), MdmError> {
        // 暂停即退出计划队列：之后点“继续”直接按普通排队启动，不再被扣。
        self.start_planned_task(id.clone());
        let task = self
            .tasks
            .lock()
            .map(|map| map.get(&id).cloned())
            .unwrap_or(None)
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;

        match task.kind {
            DownloadKind::Http => {
                if let Ok(handles) = self.http_handles.lock() {
                    if let Some(dl) = handles.get(&id) {
                        dl.cancel();
                    }
                }
            }
            DownloadKind::Hls => {
                if let Ok(map) = self.hls_cancels.lock() {
                    if let Some(flag) = map.get(&id) {
                        flag.store(true, Ordering::SeqCst);
                    }
                }
            }
            _ => {
                if let Some(hash) = self
                    .torrent_hashes
                    .lock()
                    .map(|map| map.get(&id).cloned())
                    .unwrap_or(None)
                {
                    let slot = Arc::clone(&self.torrents);
                    let download_dir = self.download_dir.clone();
                    let tasks = Arc::clone(&self.tasks);
                    let hashes = Arc::clone(&self.torrent_hashes);
                    self.runtime.spawn(async move {
                        if let Ok(session) =
                            get_torrent_session(&slot, &download_dir, &tasks, &hashes).await
                        {
                            let _ = session.pause(&hash).await;
                        }
                    });
                }
            }
        }
        self.update_state(&id, DownloadState::Paused)
    }

    pub fn resume_task(&self, id: String) -> Result<(), MdmError> {
        let task = self
            .tasks
            .lock()
            .map(|map| map.get(&id).cloned())
            .unwrap_or(None)
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;

        self.start_planned_task(id.clone());
        match task.state {
            DownloadState::Paused | DownloadState::Failed => {}
            DownloadState::Queued | DownloadState::Downloading | DownloadState::Completed => {
                return Err(MdmError::Engine {
                    reason: format!("当前状态不可恢复: {:?}", task.state),
                });
            }
        }

        match task.kind {
            DownloadKind::Http => {
                let parsed =
                    url::Url::parse(&task.source_url).map_err(|_| MdmError::InvalidInput {
                        reason: "无效的 URL".into(),
                    })?;
                let save_path = PathBuf::from(&task.save_path);
                let conns = task.active_connections;
                let shown = task.downloaded_bytes;
                self.update_state(&id, DownloadState::Queued)?;
                self.run_http(id, parsed, save_path, conns, true, shown, None);
                Ok(())
            }
            DownloadKind::Hls => {
                let parsed =
                    url::Url::parse(&task.source_url).map_err(|_| MdmError::InvalidInput {
                        reason: "无效的 URL".into(),
                    })?;
                let save_path = PathBuf::from(&task.save_path);
                // 分片下载支持断点续传：保留已下的部分和进度文件，
                // 从上次断的地方继续（见 hls::progress_path）。
                // 续传时没有页面 Referer（不进任务记录）：hls 里用播放列表自身的
                // origin 代替。
                self.update_state(&id, DownloadState::Queued)?;
                self.run_hls(id, parsed, save_path, None);
                Ok(())
            }
            _ => {
                let hash_opt = self
                    .torrent_hashes
                    .lock()
                    .map(|map| map.get(&id).cloned())
                    .unwrap_or(None);
                // hash 在且轮询循环还活着：只改状态，循环里会调 session.resume。
                // 循环已死（重启后恢复的任务没有循环在跑）：不能只改状态，
                // 否则任务会永远卡在 Queued 没人恢复它，得按原链接重新加入会话。
                let loop_alive = self
                    .torrent_loops
                    .lock()
                    .map(|set| set.contains(&id))
                    .unwrap_or(false);
                if hash_opt.is_some() && loop_alive {
                    self.update_state(&id, DownloadState::Queued)?;
                    return Ok(());
                }
                // hash 丢了（重启后恢复），或循环已死：按存的链接重新加入会话，
                // librqbit 会校验已下载的部分接着下。
                let source_url = task.source_url.clone();
                let kind = task.kind;
                let src_opt = match kind {
                    DownloadKind::TorrentMagnet => Source::magnet(&source_url),
                    DownloadKind::TorrentFile => {
                        std::fs::read(&source_url).ok().map(Source::File)
                    }
                    _ => None,
                };
                match src_opt {
                    Some(src) => {
                        // 重新加入会话时带上原来的选中文件，否则重启后继续会变全下。
                        let selected_files = task.selected_files.clone();
                        self.update_state(&id, DownloadState::Queued)?;
                        self.run_torrent(id, src, selected_files);
                        return Ok(());
                    }
                    None => {
                        return Err(MdmError::InvalidInput {
                            reason: "无法恢复种子任务：链接无效".into(),
                        });
                    }
                }
            }
        }
    }

    /// 从列表移除任务。delete_files=true 时同时删掉磁盘上的文件
    /// （HTTP 的断点续传状态、HLS 的进度文件也一起删）；false 只从列表移除，文件留着。
    pub fn remove_task(&self, id: String, delete_files: bool) -> Result<(), MdmError> {
        self.start_planned_task(id.clone());
        // 先只看任务不删：会话清理失败时返回错误，任务留在列表里可重试。
        // 以前是先删列表再 fire-and-forget 清会话，失败了界面上也显示“已删”，
        // 但 torrent 还在会话里跑，下次启动又恢复回来。
        let task = self
            .tasks
            .lock()
            .map(|map| map.get(&id).cloned())
            .unwrap_or(None)
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;

        match task.kind {
            DownloadKind::Http => {
                if let Ok(mut handles) = self.http_handles.lock() {
                    if let Some(dl) = handles.remove(&id) {
                        dl.cancel();
                    }
                }
                if delete_files {
                    // Best effort: drop the partial file and its resume state.
                    let save_path = PathBuf::from(&task.save_path);
                    let _ = std::fs::remove_file(&save_path);
                    let _ = std::fs::remove_file(mdm_engine::state::state_path(&save_path));
                }
            }
            DownloadKind::Hls => {
                if let Ok(mut map) = self.hls_cancels.lock() {
                    if let Some(flag) = map.remove(&id) {
                        flag.store(true, Ordering::SeqCst);
                    }
                }
                if delete_files {
                    let save_path = PathBuf::from(&task.save_path);
                    let _ = std::fs::remove_file(&save_path);
                    let _ = std::fs::remove_file(hls::progress_path(&save_path));
                }
            }
            _ => {
                // 磁力/种子任务：先把任务从列表里拿掉并通知 UI，点删除就立刻消失；
                // 再去清会话。会话移除可能卡在正在取元数据的 torrent 上（0 B 的任务
                // 就是这样），带超时，超时/失败也不把任务放回列表——下次会话启动
                // 时的对账会把会话里剩下的孤儿清掉。
                // hash 优先从内存 map 取；重启后 map 是空的，就从 magnet 链接的
                // btih: 或种子文件里解析。
                let hash_opt = self
                    .torrent_hashes
                    .lock()
                    .map(|mut map| map.remove(&id))
                    .unwrap_or(None)
                    .or_else(|| magnet_info_hash(&task.source_url))
                    .or_else(|| torrent_file_info_hash(&task.source_url));
                if let Ok(mut map) = self.tasks.lock() {
                    map.remove(&id);
                }
                notify_all(&self.tasks, &self.listener);
                match hash_opt {
                    Some(hash) => {
                        // 会话移除带超时，超时/失败只记日志，不报错、不把任务放回列表。
                        if let Err(e) = self.remove_torrent_from_session(&hash, delete_files) {
                            log::warn!(
                                "[BT] 删除任务 {id}：会话移除未完成 ({e})，下次启动对账时清理"
                            );
                        }
                        // session.delete 应该已经清掉了持久化文件；再显式删一次兜底。
                        // 注意：只在删任务时清这两个文件；还在列表里的任务照样存着，
                        // 磁力断点续传就靠它俩。
                        let session_dir =
                            self.download_dir.join(".torrent-state").join("session");
                        let lower = hash.to_ascii_lowercase();
                        let _ = std::fs::remove_file(
                            session_dir.join(format!("{lower}.torrent")),
                        );
                        let _ = std::fs::remove_file(
                            session_dir.join(format!("{lower}.bitv")),
                        );
                    }
                    None => {
                        // 解析不出 hash：这次删不掉会话里的 torrent，
                        // 下次会话启动时的对账会把它当孤儿清掉。
                        log::warn!(
                            "[BT] 删除任务 {id}：解析不出 info-hash，会话里的 torrent 将在下次启动对账时清理"
                        );
                    }
                }
                return Ok(());
            }
        }
        // 清理成功后才从列表里拿掉任务。
        if let Ok(mut map) = self.tasks.lock() {
            map.remove(&id);
        }
        notify_all(&self.tasks, &self.listener);
        Ok(())
    }

    /// Rename a completed HTTP/HLS download and persist its new path/title.
    /// Active downloads and torrent directories are intentionally left unchanged.
    pub fn rename_task(&self, id: String, new_title: String) -> Result<(), MdmError> {
        let requested = clean_filename(Some(new_title))
            .filter(|name| name != "." && name != ".." && !name.chars().any(char::is_control))
            .ok_or_else(|| MdmError::InvalidInput {
                reason: "文件名无效".into(),
            })?;
        let mut tasks = self.tasks.lock().map_err(|_| MdmError::Engine {
            reason: "任务列表暂不可用".into(),
        })?;
        let task = tasks
            .get(&id)
            .cloned()
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;
        if task.state != DownloadState::Completed {
            return Err(MdmError::Engine {
                reason: "请等待下载完成后再重命名".into(),
            });
        }
        if !matches!(task.kind, DownloadKind::Http | DownloadKind::Hls) {
            return Err(MdmError::Engine {
                reason: "当前仅支持重命名已完成的 HTTP/HLS 文件".into(),
            });
        }

        let source = PathBuf::from(&task.save_path);
        if source.parent() != Some(self.download_dir.as_path()) || !source.is_file() {
            return Err(MdmError::Storage {
                reason: "找不到下载文件，无法重命名".into(),
            });
        }
        let destination = source.with_file_name(&requested);
        if source == destination {
            return Ok(());
        }
        if destination.exists() {
            return Err(MdmError::Storage {
                reason: "同名文件已存在，请换一个名称".into(),
            });
        }
        std::fs::rename(&source, &destination).map_err(|e| MdmError::Storage {
            reason: format!("重命名失败: {e}"),
        })?;

        // 文件已完成，不再需要旧名称对应的断点/分片状态文件。
        match task.kind {
            DownloadKind::Http => {
                let _ = std::fs::remove_file(mdm_engine::state::state_path(&source));
            }
            DownloadKind::Hls => {
                let _ = std::fs::remove_file(hls::progress_path(&source));
            }
            _ => {}
        }
        if let Some(updated) = tasks.get_mut(&id) {
            updated.title = requested;
            updated.save_path = destination.to_string_lossy().to_string();
        }
        drop(tasks);
        notify_all(&self.tasks, &self.listener);
        Ok(())
    }

    /// 换下载地址（链接过期时用）：只改 source_url，保留任务 id、已下文件和
    /// HTTP state / HLS 进度文件，改完回到“已暂停”，由用户点“继续”走断点续传。
    /// 注意：HTTP 换链接后能否续传取决于新链接的文件和旧 state 是否一致，
    /// 不一致时上游会从头下；HLS 进度文件按地址校验，换地址后从头下。
    /// 只允许已暂停/失败的 HTTP/HLS 任务换地址（下载中换地址没有意义，
    /// 磁力/种子任务没有“过期链接”这回事）。
    pub fn update_task_source_url(&self, id: String, new_url: String) -> Result<(), MdmError> {
        let parsed = url::Url::parse(&new_url).map_err(|_| MdmError::InvalidInput {
            reason: "无效的 URL".into(),
        })?;
        let mut tasks = self.tasks.lock().map_err(|_| MdmError::Engine {
            reason: "任务列表暂不可用".into(),
        })?;
        let task = tasks
            .get_mut(&id)
            .ok_or_else(|| MdmError::NotFound { id: id.clone() })?;
        if !matches!(task.state, DownloadState::Paused | DownloadState::Failed) {
            return Err(MdmError::Engine {
                reason: "请先暂停下载，再更新链接".into(),
            });
        }
        match task.kind {
            DownloadKind::Http => match parsed.scheme() {
                "http" | "https" | "ftp" | "ftps" | "ftpes" => {}
                other => {
                    return Err(MdmError::InvalidInput {
                        reason: format!("不支持的协议: {other}"),
                    });
                }
            },
            DownloadKind::Hls => match parsed.scheme() {
                "http" | "https" => {}
                other => {
                    return Err(MdmError::InvalidInput {
                        reason: format!("不支持的协议: {other}"),
                    });
                }
            },
            _ => {
                return Err(MdmError::Engine {
                    reason: "磁力/种子任务不支持更新链接".into(),
                });
            }
        }
        task.source_url = new_url;
        // 旧地址的错误已经没意义了，清掉；状态回到已暂停，等用户点“继续”。
        task.error_message = None;
        task.state = DownloadState::Paused;
        drop(tasks);
        notify_all(&self.tasks, &self.listener);
        Ok(())
    }

    pub fn list_tasks(&self) -> Vec<DownloadTask> {
        self.tasks
            .lock()
            .map(|map| map.values().cloned().collect())
            .unwrap_or_default()
    }

    /// 启动时恢复一条已保存的任务记录：只插回列表，不启动下载。
    /// 正在下载中的任务恢复为已暂停，由用户点“继续”再下；
    /// 已完成 / 失败的保持原状态。
    pub fn restore_task(&self, task: DownloadTask) -> Result<(), MdmError> {
        let mut task = task;
        if matches!(
            task.state,
            DownloadState::Downloading | DownloadState::Queued
        ) {
            task.state = DownloadState::Paused;
        }
        task.speed_bytes_per_sec = 0;
        task.upload_speed_bytes_per_sec = 0;
        task.active_connections = 0;
        // 磁力/种子任务：把 hash 写回内存 map，否则重启后暂停/删除都找不到它
        // （删除时 session.remove 不执行，就是删了又回来的根因之一）。
        // 注意只写 map，不启动会话；会话启动时由 get_torrent_session 里的对账处理。
        let hash_opt = match task.kind {
            DownloadKind::TorrentMagnet => magnet_info_hash(&task.source_url),
            DownloadKind::TorrentFile => torrent_file_info_hash(&task.source_url),
            _ => None,
        };
        if let Some(hash) = hash_opt {
            if let Ok(mut map) = self.torrent_hashes.lock() {
                map.insert(task.id.clone(), hash);
            }
        }
        self.insert_task(task);
        Ok(())
    }
}

impl DownloadEngine {
    /// 新建任务时登记计划标记（必须在 run_* 之前，免得任务先抢到并发位）。
    /// 放非 export impl：export impl 里的方法会被 UniFFI 全部导出到 Kotlin，
    /// 这个内部辅助（&str 参数）不该出现在绑定里。
    fn mark_planned(&self, id: &str, planned: bool) {
        if planned {
            if let Ok(mut set) = self.planned_tasks.lock() {
                set.insert(id.to_string());
            }
        }
    }

    /// 取一份种子元数据并转成文件列表（给选择对话框用）。
    /// 磁力要走 DHT（120 秒超时），种子文件直接从文件字节解析，不用等 peer。
    async fn metadata_file_list(
        session: &Arc<Torrents>,
        src: &Source,
    ) -> Result<MagnetMetadata, MdmError> {
        let meta = session
            .metadata(src, Duration::from_secs(120), None)
            .await
            .map_err(|e| MdmError::Engine {
                reason: format!("获取种子信息失败: {e}"),
            })?;
        Ok(MagnetMetadata {
            name: meta.name.clone(),
            files: meta
                .files
                .iter()
                .enumerate()
                .filter(|(_, f)| !f.padding)
                .map(|(i, f)| MagnetFileInfo {
                    index: i as u32,
                    name: f.path.to_string_lossy().to_string(),
                    size: f.size,
                })
                .collect(),
        })
    }

    fn insert_task(&self, task: DownloadTask) {
        if let Ok(mut map) = self.tasks.lock() {
            map.insert(task.id.clone(), task);
        }
        notify_all(&self.tasks, &self.listener);
    }

    fn update_state(&self, id: &str, state: DownloadState) -> Result<(), MdmError> {
        let mut found = false;
        if let Ok(mut map) = self.tasks.lock() {
            if let Some(task) = map.get_mut(id) {
                task.state = state;
                // 离开 Failed 状态时清掉旧的错误信息：之前这里只改 state，
                // 全仓没有任何地方清 error_message，所以任务点了“继续”、
                // 甚至后来下完了，行上还挂着上次失败的红字。
                // 暂停时清掉也合理：已暂停的任务不应挂着旧错误。
                task.error_message = None;
                found = true;
            }
        }
        if !found {
            return Err(MdmError::NotFound { id: id.to_string() });
        }
        notify_all(&self.tasks, &self.listener);
        Ok(())
    }

    /// 把一个 torrent 从 BT 会话里同步移除（session.remove 会更新 session.json
    /// 持久化），失败时返回错误，调用方不要吞掉。
    /// 只在 Kotlin/JNI 线程上调（remove_task 的调用方），不要在运行时里调：
    /// 里面用了 block_on，在运行时 worker 线程上调会 panic。
    fn remove_torrent_from_session(&self, hash: &str, delete_files: bool) -> Result<(), MdmError> {
        match self.torrents.try_lock() {
            Ok(guard) if guard.is_none() => {
                // 会话没启动：拿着 guard 删持久化文件（别的线程这时启动不了会话）。
                // 等 guard 放掉、会话下次启动时读到 .torrent 文件没了，
                // 上游 prepare_saved 会把 session.json 里这条也清掉，恢复不了。
                // 注意这里不启动会话：只为删一个 torrent 而启动整个会话，
                // 反而会把 session.json 里的孤儿全恢复回来开始下载。
                let session_dir = self.download_dir.join(".torrent-state").join("session");
                let lower = hash.to_ascii_lowercase();
                let _ = std::fs::remove_file(session_dir.join(format!("{lower}.torrent")));
                let _ = std::fs::remove_file(session_dir.join(format!("{lower}.bitv")));
                Ok(())
            }
            _ => {
                // 会话在跑（或正在启动）：同步等 session.remove 完成再返回，
                // 但最多等 15 秒——卡在取元数据的 torrent 上会一直等不到，
                // 超时就放手（任务已经从列表拿掉了，下次启动对账会清孤儿）。
                let slot = Arc::clone(&self.torrents);
                let download_dir = self.download_dir.clone();
                let tasks = Arc::clone(&self.tasks);
                let hashes = Arc::clone(&self.torrent_hashes);
                let hash = hash.to_string();
                self.runtime.block_on(async move {
                    let fut = async {
                        let session = get_torrent_session(&slot, &download_dir, &tasks, &hashes)
                            .await
                            .map_err(|e| MdmError::Engine { reason: e })?;
                        // 先停掉 torrent 再移除：正在下载时直接 remove 会被卡住
                        // （11-28 ANR 就是卡在这里，界面上点删除没反应），停稳了再删。
                        // pause 失败不拦删除，继续走 remove。
                        let _ = session.pause(&hash).await;
                        session.remove(&hash, delete_files).await.map_err(|e| {
                            MdmError::Engine {
                                reason: format!("从 BT 会话移除失败: {e}"),
                            }
                        })
                    };
                    match tokio::time::timeout(std::time::Duration::from_secs(15), fut).await {
                        Ok(r) => r,
                        Err(_) => {
                            log::warn!("[BT] 会话移除超时（15 秒），放手不管，下次启动对账清理");
                            Ok(())
                        }
                    }
                })
            }
        }
    }

    /// Start (or resume) a real HTTP/FTP download with the upstream engine,
    /// polling its snapshot and mirroring progress into the task list.
    fn run_http(
        &self,
        task_id: String,
        url: url::Url,
        save_path: PathBuf,
        connections: u32,
        resume: bool,
        shown: u64,
        referer: Option<String>,
    ) {
        let mut opts = Options::default();
        opts.max_connections = connections.clamp(1, 32);
        let limit = self.speed_limit_bps.lock().map(|g| *g).unwrap_or(0);
        opts.speed_limit = if limit == 0 { None } else { Some(limit) };

        // 浏览器抓到的链接把所在页面地址当 Referer 一起传下去：有些站对不带
        // Referer 的请求直接回 403（按过期报）。只接受能解析成 URL 的值；
        // 续传/恢复时没有 Referer（不进任务记录），直接不带。
        let referer = referer.filter(|r| url::Url::parse(r).is_ok());
        let mut headers = http::HeaderMap::new();
        if let Some(r) = referer.as_deref() {
            if let Ok(v) = http::HeaderValue::from_str(r) {
                headers.insert(http::header::REFERER, v);
            }
        }

        let req = Request {
            url,
            headers,
            dest: Destination::Free(save_path.clone()),
        };

        let tasks = Arc::clone(&self.tasks);
        let listener = Arc::clone(&self.listener);
        let handles = Arc::clone(&self.http_handles);
        let max_concurrent_tasks = Arc::clone(&self.max_concurrent_tasks);
        let active_tasks = Arc::clone(&self.active_tasks);
        let planned_tasks = Arc::clone(&self.planned_tasks);
        let run_tokens = Arc::clone(&self.run_tokens);
        let my_token = self.next_run_token.fetch_add(1, Ordering::Relaxed);
        if let Ok(mut tokens) = run_tokens.lock() {
            tokens.insert(task_id.clone(), my_token);
        }
        self.runtime.spawn(async move {
            let Some(_task_slot) = acquire_task_slot(
                &tasks,
                &listener,
                &task_id,
                &max_concurrent_tasks,
                &active_tasks,
                &planned_tasks,
            )
            .await
            else {
                return;
            };
            // 关键修复：Download::start / resume_or_start 内部用 tokio::spawn
            // 启动下载任务，必须在 tokio 运行时上下文里调用。在 UniFFI 的
            // JNI 线程上直接调用会 panic（"there is no reactor running"），
            // 任务行就永远卡在 0 B/s。移到 spawn 的异步块里就有了运行时上下文。
            log::info!(
                "[HTTP] 启动引擎: url={} dest={:?} 连接数={} resume={}",
                req.url,
                save_path,
                connections,
                resume
            );
            let dl = Arc::new(if resume {
                mdm_engine::download::Download::resume_or_start(
                    mdm_engine::state::state_path(&save_path),
                    req,
                    opts,
                    None,
                    shown,
                )
            } else {
                mdm_engine::download::Download::start(req, opts)
            });
            log::info!("[HTTP] 引擎已启动，开始轮询快照");
            if let Ok(mut h) = handles.lock() {
                h.insert(task_id.clone(), Arc::clone(&dl));
            }

            let mut polls: u64 = 0;
            let mut last_state = String::new();
            loop {
                let snap = dl.snapshot();
                let speed: u64 = snap.connections.iter().map(|c| c.speed).sum();
                polls += 1;
                let state_name = format!("{:?}", snap.state);
                if state_name != last_state {
                    log::info!(
                        "[HTTP] 状态变化: {} -> {} (已下 {} / 总计 {:?})",
                        last_state,
                        state_name,
                        snap.downloaded,
                        snap.size
                    );
                    last_state = state_name;
                }
                if polls % 10 == 0 {
                    log::info!(
                        "[HTTP] 轮询 #{}: 状态={:?} 已下={} 总计={:?} 速度={} 连接数={} 错误={:?}",
                        polls,
                        snap.state,
                        snap.downloaded,
                        snap.size,
                        speed,
                        snap.connections.len(),
                        snap.error
                    );
                }
                let terminal = match &snap.state {
                    EngineState::Done => Some(DownloadState::Completed),
                    EngineState::Failed => Some(DownloadState::Failed),
                    EngineState::Cancelled => Some(DownloadState::Paused),
                    _ => None,
                };
                let error = snap.error.clone();
                let downloaded = snap.downloaded;
                let total = snap.size.unwrap_or(0);
                let file = snap.file.clone();
                update_task(&tasks, &listener, &task_id, |t| {
                    t.downloaded_bytes = downloaded;
                    t.total_bytes = total;
                    t.speed_bytes_per_sec = speed;
                    if let Some(path) = &file {
                        t.save_path = path.to_string_lossy().to_string();
                    }
                    if let Some(state) = terminal {
                        t.state = state;
                        if state == DownloadState::Failed {
                            t.error_message = Some(
                                error
                                    .clone()
                                    .map(|e| expired_link_message(&e))
                                    .unwrap_or_else(|| "下载失败".to_string()),
                            );
                        }
                        if state == DownloadState::Completed {
                            t.speed_bytes_per_sec = 0;
                        }
                    }
                });
                if terminal.is_some() {
                    log::info!(
                        "[HTTP] 结束: 状态={:?} 已下={} 总计={} 错误={:?}",
                        snap.state,
                        downloaded,
                        total,
                        error
                    );
                    break;
                }
                tokio::time::sleep(Duration::from_millis(500)).await;
            }
            let is_current = run_tokens
                .lock()
                .map(|m| m.get(&task_id).copied() == Some(my_token))
                .unwrap_or(false);
            if is_current {
                if let Ok(mut h) = handles.lock() {
                    h.remove(&task_id);
                }
                if let Ok(mut tokens) = run_tokens.lock() {
                    tokens.remove(&task_id);
                }
            }
        });
    }

    /// 下载一个 m3u8 视频：用上游打过补丁的 TLS 客户端拉播放列表和分片，
    /// 进度直接写进任务列表。
    fn run_hls(&self, task_id: String, url: url::Url, save_path: PathBuf, referer: Option<String>) {
        let tasks = Arc::clone(&self.tasks);
        let listener = Arc::clone(&self.listener);
        let cancels = Arc::clone(&self.hls_cancels);
        let retry_settings = Arc::clone(&self.retry_settings);
        let remove_ads = Arc::clone(&self.remove_ads);
        let hls_parallel_segments = Arc::clone(&self.hls_parallel_segments);
        let max_concurrent_tasks = Arc::clone(&self.max_concurrent_tasks);
        let active_tasks = Arc::clone(&self.active_tasks);
        let planned_tasks = Arc::clone(&self.planned_tasks);
        let run_tokens = Arc::clone(&self.run_tokens);
        let my_token = self.next_run_token.fetch_add(1, Ordering::Relaxed);
        let cancel = Arc::new(AtomicBool::new(false));
        // Referer 只接受能解析成 URL 的值；没有就由 hls 里用播放列表自身的 origin 代替。
        let referer = referer.filter(|r| url::Url::parse(r).is_ok());
        if let Ok(mut tokens) = run_tokens.lock() {
            tokens.insert(task_id.clone(), my_token);
        }
        if let Ok(mut map) = cancels.lock() {
            map.insert(task_id.clone(), Arc::clone(&cancel));
        }
        self.runtime.spawn(async move {
            let Some(_task_slot) = acquire_task_slot(
                &tasks,
                &listener,
                &task_id,
                &max_concurrent_tasks,
                &active_tasks,
                &planned_tasks,
            )
            .await
            else {
                let is_current = run_tokens
                    .lock()
                    .map(|m| m.get(&task_id).copied() == Some(my_token))
                    .unwrap_or(false);
                if is_current {
                    if let Ok(mut map) = cancels.lock() {
                        map.remove(&task_id);
                    }
                    if let Ok(mut tokens) = run_tokens.lock() {
                        tokens.remove(&task_id);
                    }
                }
                return;
            };
            // 复用上游的 TLS 配置：Android 上走纯 Rust WebPKI 校验
            //（rustls-platform-verifier 在这里永远初始化失败，见 #29）。
            let client = match mdm_engine::tls::configure(reqwest::Client::builder())
                .user_agent(mdm_engine::agent::automatic())
                .connect_timeout(Duration::from_secs(15))
                .read_timeout(Duration::from_secs(30))
                .timeout(Duration::from_secs(120))
                .build()
            {
                Ok(c) => c,
                Err(e) => {
                    fail_task(
                        &tasks,
                        &listener,
                        &task_id,
                        format!("创建网络客户端失败: {e}"),
                    );
                    let is_current = run_tokens
                        .lock()
                        .map(|m| m.get(&task_id).copied() == Some(my_token))
                        .unwrap_or(false);
                    if is_current {
                        if let Ok(mut map) = cancels.lock() {
                            map.remove(&task_id);
                        }
                        if let Ok(mut tokens) = run_tokens.lock() {
                            tokens.remove(&task_id);
                        }
                    }
                    return;
                }
            };
            // 出错自动重试（设置里可改，默认开）：分片拉取失败（网关抖动）时先自己重试，
            // 每次都靠断点续传进度文件从断的地方接着下；次数用完才标失败。
            // “始终重试”关着时，还没下到任何字节就失败的（链接失效、地址不对）不重试。
            // 去广告开关和并发数读一次，整次下载（包括重试）都用这个值。
            let remove_ads = remove_ads.lock().map(|g| *g).unwrap_or(false);
            let parallel_segments = hls_parallel_segments.lock().map(|g| *g).unwrap_or(8) as usize;
            let mut attempt = 0u32;
            let result: Result<(), String> = loop {
                attempt += 1;
                let r = hls::download_hls(
                    &client,
                    url.as_str(),
                    &save_path,
                    &cancel,
                    |downloaded, total, speed, completed_segments, total_segments| {
                        update_task(&tasks, &listener, &task_id, |t| {
                            t.downloaded_bytes = downloaded;
                            t.total_bytes = total;
                            t.speed_bytes_per_sec = speed;
                            t.completed_segments = completed_segments;
                            t.total_segments = total_segments;
                        });
                    },
                    remove_ads,
                    parallel_segments,
                    // 重试循环里每次调用都要一份：clone 出来传进去。
                    referer.clone(),
                )
                .await;
                if r.is_ok() {
                    break r;
                }
                let e = r.unwrap_err();
                if e == hls::ERR_CANCELLED || hls::is_link_expired_error(&e) {
                    // 取消和链接过期都不重试：过期链接换地址才行，一直重试没用。
                    break Err(e);
                }
                let rs = retry_settings.lock().map(|g| *g).unwrap_or_default();
                if !rs.enabled {
                    break Err(e);
                }
                // 已下字节数（回调里写进任务了）：0 字节说明播放列表都没拉到，
                // 多半是链接失效；除非开了“始终重试”，否则不重试。
                let downloaded = tasks
                    .lock()
                    .map(|map| map.get(&task_id).map(|t| t.downloaded_bytes).unwrap_or(0))
                    .unwrap_or(0);
                if downloaded == 0 && !rs.always {
                    break Err(e);
                }
                // attempt 是已试的次数（含首次）：重试次数 = attempt - 1；
                // max_attempts 为 0 表示无限。
                if rs.max_attempts != 0 && attempt > rs.max_attempts {
                    break Err(e);
                }
                log::warn!(
                    "[HLS] 第 {attempt} 次尝试失败（已下 {downloaded} 字节），{} 秒后自动重试: {e}",
                    rs.delay_secs
                );
                for _ in 0..rs.delay_secs {
                    if cancel.load(Ordering::Relaxed) {
                        break;
                    }
                    tokio::time::sleep(std::time::Duration::from_secs(1)).await;
                }
                if cancel.load(Ordering::Relaxed) {
                    break Err(hls::ERR_CANCELLED.to_string());
                }
            };
            let is_current = run_tokens
                .lock()
                .map(|m| m.get(&task_id).copied() == Some(my_token))
                .unwrap_or(false);
            if is_current {
                match result {
                    Ok(()) => {
                        update_task(&tasks, &listener, &task_id, |t| {
                            t.state = DownloadState::Completed;
                            t.speed_bytes_per_sec = 0;
                        });
                        log::info!("[HLS] 完成: {:?}", save_path);
                    }
                    Err(e) if e == hls::ERR_CANCELLED => {
                        update_task(&tasks, &listener, &task_id, |t| {
                            t.state = DownloadState::Paused;
                            t.speed_bytes_per_sec = 0;
                        });
                    }
                    Err(e) => {
                        fail_task(&tasks, &listener, &task_id, expired_link_message(&e));
                    }
                }
                if let Ok(mut map) = cancels.lock() {
                    map.remove(&task_id);
                }
                if let Ok(mut tokens) = run_tokens.lock() {
                    tokens.remove(&task_id);
                }
            }
        });
    }

    /// Fetch a magnet's metadata, add it to the BT session, and poll its stats.
    fn run_torrent(&self, task_id: String, src: Source, files: Option<Vec<u32>>) {
        // 磁力先补公共 tracker 再取元数据：只带 UDP tracker / 无 tracker 的磁力
        // 在 TUN 代理下 DHT 和 UDP 都不通，不补 HTTP tracker 就永远找不到 peer。
        let src = match src {
            Source::Magnet(uri) => Source::Magnet(magnet_with_public_trackers(&uri)),
            other => other,
        };
        let tasks = Arc::clone(&self.tasks);
        let listener = Arc::clone(&self.listener);
        let hashes = Arc::clone(&self.torrent_hashes);
        let loops = Arc::clone(&self.torrent_loops);
        let slot = Arc::clone(&self.torrents);
        let download_dir = self.download_dir.clone();
        let dl_limit = Arc::clone(&self.speed_limit_bps);
        let ul_limit = Arc::clone(&self.upload_limit_bps);
        let max_concurrent_tasks = Arc::clone(&self.max_concurrent_tasks);
        let active_tasks = Arc::clone(&self.active_tasks);
        let planned_tasks = Arc::clone(&self.planned_tasks);
        // 选中文件索引转成 librqbit 要的 usize（None = 全下）。
        // 轮询循环里对比任务的选中列表：用户中途改选时调 session.choose 应用。
        let mut applied_files: Option<Vec<u32>> = files.clone();
        let files_usize: Option<Vec<usize>> =
            files.map(|v| v.into_iter().map(|i| i as usize).collect());

        self.runtime.spawn(async move {
            // 轮询循环存活标记：resume_task 靠它判断“有没有循环在跑、能接住 Queued”。
            // 循环结束（完成/失败/任务删除/统计出错）时 guard 析构，自动摘掉标记。
            let _loop_guard = TorrentLoopGuard {
                loops,
                id: task_id.clone(),
            };
            let Some(task_slot) = acquire_task_slot(
                &tasks,
                &listener,
                &task_id,
                &max_concurrent_tasks,
                &active_tasks,
                &planned_tasks,
            )
            .await
            else {
                return;
            };
            let mut task_slot = Some(task_slot);
            let session = match get_torrent_session(&slot, &download_dir, &tasks, &hashes).await {
                Ok(s) => s,
                Err(e) => {
                    log::error!("BT 会话启动失败: {e}");
                    fail_task(&tasks, &listener, &task_id, e);
                    return;
                }
            };

            // 刚启动的会话也要套用已存的上下行限速
            //（set_*_limit_bps 只对调用时已存在的会话生效）。
            {
                let dl = dl_limit.lock().map(|g| *g).unwrap_or(0);
                let ul = ul_limit.lock().map(|g| *g).unwrap_or(0);
                session.set_download_limit(if dl == 0 { None } else { Some(dl) });
                session.set_upload_limit(if ul == 0 { None } else { Some(ul) });
            }

            log::info!("正在获取种子信息…");
            // 取元数据最长等 120 秒，期间界面上毫无动静像卡死。30 秒还没拿到
            // 就先在任务行上挂一句提示，拿到后清掉。
            {
                let tasks = Arc::clone(&tasks);
                let listener = Arc::clone(&listener);
                let task_id = task_id.clone();
                tokio::spawn(async move {
                    tokio::time::sleep(Duration::from_secs(30)).await;
                    update_task(&tasks, &listener, &task_id, |t| {
                        if t.state == DownloadState::Downloading && t.total_bytes == 0 {
                            t.error_message = Some(
                                "正在找 peer 取种子信息…若一直不动，多半代理拦截了 UDP 或种子无源"
                                    .to_string(),
                            );
                        }
                    });
                });
            }
            let meta = match session
                .metadata(&src, Duration::from_secs(120), None)
                .await
            {
                Ok(m) => m,
                Err(e) => {
                    log::error!("获取种子信息失败: {e}");
                    fail_task(
                        &tasks,
                        &listener,
                        &task_id,
                        format!(
                            "获取种子信息失败: {e}。可能无源，或代理拦截了 UDP（DHT/UDP tracker），可关代理或把 mdm 排除出代理再试"
                        ),
                    );
                    return;
                }
            };
            log::info!("已获取种子信息: {} ({} 字节)", meta.name, meta.total());
            let folder = meta.folder_in(&download_dir);
            update_task(&tasks, &listener, &task_id, |t| {
                t.error_message = None;
                t.title = meta.name.clone();
                t.save_path = folder.to_string_lossy().to_string();
                t.total_bytes = meta.total();
            });

            // 下载阶段同样补公共 tracker（私有种子上游自动跳过）；
            // 取元数据时已经遇到的 peer 直接传进去，不要扔掉重新找——
            // UDP 不通时第二轮发现很可能一个 peer 都找不到，任务就一直不动。
            let torrent_bytes = public_trackers::add_to(&meta.torrent, &public_tracker_list())
                .unwrap_or_else(|| meta.torrent.clone());
            let hash = match session
                .add(
                    &torrent_bytes,
                    &download_dir,
                    files_usize,
                    meta.peers.clone(),
                    false,
                )
                .await
            {
                Ok(h) => h,
                Err(e) => {
                    fail_task(&tasks, &listener, &task_id, format!("添加种子失败: {e}"));
                    return;
                }
            };
            if let Ok(mut map) = hashes.lock() {
                map.insert(task_id.clone(), hash.clone());
            }
            let paused_before_poll = tasks
                .lock()
                .ok()
                .and_then(|map| map.get(&task_id).map(|task| task.state == DownloadState::Paused))
                .unwrap_or(true);
            if paused_before_poll {
                let _ = session.pause(&hash).await;
                drop(task_slot.take());
            }

            let mut polls: u64 = 0;
            // 无 peer 计时：长时间 0 peer 就在任务行上给提示，别让用户干等猜。
            let mut no_peer_since: Option<std::time::Instant> = None;
            loop {
                let state = tasks
                    .lock()
                    .ok()
                    .and_then(|map| map.get(&task_id).map(|task| task.state));
                let Some(state) = state else { break };
                if state == DownloadState::Queued && task_slot.is_none() {
                    let Some(next_slot) = acquire_task_slot(
                        &tasks,
                        &listener,
                        &task_id,
                        &max_concurrent_tasks,
                        &active_tasks,
                        &planned_tasks,
                    )
                    .await
                    else {
                        continue;
                    };
                    if let Err(error) = session.resume(&hash).await {
                        fail_task(&tasks, &listener, &task_id, format!("恢复 BT 下载失败: {error}"));
                        break;
                    }
                    task_slot = Some(next_slot);
                }
                match session.stats(&hash) {
                    Ok(stats) => {
                        polls += 1;
                        if polls % 10 == 1 {
                            log::info!(
                                "[BT] 轮询 #{}: 阶段={:?} 已下={} 总计={} 速度={}  peers={} 错误={:?}",
                                polls,
                                stats.phase,
                                stats.done,
                                stats.total,
                                stats.down_speed,
                                stats.peers_live,
                                stats.error
                            );
                        }
                        let terminal = match stats.phase {
                            TorrentPhase::Finished => Some(DownloadState::Completed),
                            TorrentPhase::Error => Some(DownloadState::Failed),
                            TorrentPhase::Paused => Some(DownloadState::Paused),
                            _ => None,
                        };
                        let err = stats.error.clone();
                        // 60 秒没连上任何 peer：多半是代理吞了 UDP（DHT/UDP tracker
                        // 全灭）或种子无源。提示写进 error_message 显示在任务行上，
                        // 连上 peer 后自动清掉。只在真下载状态提示，排队/暂停不算。
                        let stall_hint = if stats.peers_live == 0
                            && stats.down_speed == 0.0
                            && terminal.is_none()
                            && state == DownloadState::Downloading
                        {
                            let since = *no_peer_since
                                .get_or_insert_with(std::time::Instant::now);
                            (since.elapsed() >= Duration::from_secs(60)).then(|| {
                                "暂无 peer：可能代理拦截了 UDP（DHT/UDP tracker），或种子无源；可关代理/排除 mdm 后重试"
                                    .to_string()
                            })
                        } else {
                            if stats.peers_live > 0 {
                                no_peer_since = None;
                            }
                            None
                        };
                        update_task(&tasks, &listener, &task_id, |t| {
                            t.downloaded_bytes = stats.done;
                            t.total_bytes = stats.total;
                            t.speed_bytes_per_sec = stats.down_speed as u64;
                            t.upload_speed_bytes_per_sec = stats.up_speed as u64;
                            t.active_connections = stats.peers_live as u32;
                            if let Some(state) = terminal {
                                if !(state == DownloadState::Paused && t.state == DownloadState::Queued) {
                                    t.state = state;
                                }
                                if state == DownloadState::Failed {
                                    t.error_message =
                                        err.clone().or_else(|| Some("BT 下载失败".to_string()));
                                }
                                if state == DownloadState::Completed {
                                    t.speed_bytes_per_sec = 0;
                                }
                            }
                            if terminal.is_none() {
                                // 有提示就挂上；连上 peer（stall_hint 变 None 且
                                // peers>0）时清掉，别让旧提示一直挂着。
                                if stall_hint.is_some() {
                                    t.error_message = stall_hint.clone();
                                } else if stats.peers_live > 0
                                    && t.error_message
                                        .as_deref()
                                        .is_some_and(|m| m.starts_with("暂无 peer"))
                                {
                                    t.error_message = None;
                                }
                            }
                        });
                        if terminal == Some(DownloadState::Paused) {
                            drop(task_slot.take());
                        }
                        if matches!(terminal, Some(DownloadState::Completed | DownloadState::Failed))
                        {
                            // 下完了就把 torrent 从会话里摘掉（只摘会话，文件留着）：
                            // 不然它还留在会话持久化里，下次会话启动时发现文件被人在外面删了，
                            // 就会当成缺片重新下载——列表里还是"已完成"，文件却悄悄回来了。
                            // 只处理 Completed：Failed 的留着，方便用户点继续重试。
                            if terminal == Some(DownloadState::Completed) {
                                if let Err(e) = session.remove(&hash, false).await {
                                    log::warn!("[BT] 下完摘掉会话失败 {hash}: {e}");
                                }
                            }
                            break;
                        }
                        // Task deleted from the list: stop polling.
                        let gone = tasks
                            .lock()
                            .map(|map| !map.contains_key(&task_id))
                            .unwrap_or(true);
                        if gone {
                            break;
                        }
                    }
                    Err(_) => break,
                }
                // 中途改选文件：选中列表变了就应用到会话（未勾的停下、新勾的
                // 接着下），不用停任务重建。choose 失败下轮再试，不清标记。
                let current_files = tasks
                    .lock()
                    .ok()
                    .and_then(|map| map.get(&task_id).map(|t| t.selected_files.clone()));
                if let Some(current) = current_files {
                    if current != applied_files {
                        if let Some(selected) = &current {
                            let set: HashSet<usize> =
                                selected.iter().map(|i| *i as usize).collect();
                            match session.choose(&hash, &set).await {
                                Ok(()) => {
                                    log::info!(
                                        "[BT] 改选文件已应用：{} 个文件",
                                        selected.len()
                                    );
                                    applied_files = current;
                                }
                                Err(e) => {
                                    log::warn!("[BT] 改选文件应用失败，下轮重试: {e}");
                                }
                            }
                        } else {
                            applied_files = current;
                        }
                    }
                }
                tokio::time::sleep(Duration::from_secs(1)).await;
            }
        });
    }
}

fn extract_magnet_dn(uri: &str) -> Option<String> {
    let query = uri.split_once('?')?.1;
    query.split('&').find_map(|part| {
        let val = part.strip_prefix("dn=")?;
        let plus_decoded = val.replace('+', " ");
        let decoded = percent_decode_utf8(&plus_decoded);
        sanitize_filename(&decoded)
    })
}

fn percent_decode_utf8(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(h), Some(l)) = (
                (bytes[i + 1] as char).to_digit(16),
                (bytes[i + 2] as char).to_digit(16),
            ) {
                out.push(((h << 4) | l) as u8);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}
