//! HLS (m3u8) 视频下载：解析播放列表，下载分片并合并成一个 .ts 文件。
//!
//! v1 范围：点播（VOD）播放列表；主播放列表自动选最高码率；支持 AES-128
//! 分片加密（#EXT-X-KEY）和 BYTERANGE 分片；直播（无 ENDLIST）只下载本次
//! 取到的分片；fMP4（EXT-X-MAP）暂不支持。输出是拼接的 MPEG-TS，可用
//! VLC / MX Player 等播放。下载不走全局限速（走自己的 reqwest 客户端）。

use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Instant;

use aes::Aes128;
use cbc::cipher::block_padding::Pkcs7;
use cbc::cipher::{BlockDecryptMut, KeyIvInit};
use cbc::Decryptor;
use m3u8_rs::{KeyMethod, Playlist};
use tokio::fs::{File, OpenOptions};
use tokio::io::AsyncWriteExt;

/// 取消时返回的错误文本，lib.rs 靠它把任务标成“已暂停”。
pub const ERR_CANCELLED: &str = "下载已取消";

/// 链接已过期（401/403/404/410）：按上游 wants_new_address() 的分类，
/// 这组状态码就是“地址过期了，重试也没用，要个新地址”。
/// fetch_bytes_once 遇到就直接返回这个，不再原样贴 HTTP 状态。
pub const ERR_LINK_EXPIRED: &str = "链接已过期，请重新复制下载地址";

/// 是不是链接过期错误（ERR_LINK_EXPIRED 本身）。
pub fn is_link_expired_error(e: &str) -> bool {
    e == ERR_LINK_EXPIRED
}

/// HTTP 状态码是不是“链接过期”那组（401/403/404/410）。
fn is_expired_status(status: u16) -> bool {
    matches!(status, 401 | 403 | 404 | 410)
}

/// 断点续传进度文件：放在输出文件旁边，内容是三行：
/// 播放列表地址、分片总数、已写完的分片数。
/// 任务失败或取消时保留，下次继续时从这里接着下；
/// 任务完成或删除时删掉。地址或总数对不上就从头开始。
pub fn progress_path(out_path: &Path) -> PathBuf {
    PathBuf::from(format!("{}.hlsprogress", out_path.display()))
}

fn is_cancelled(cancel: &Arc<AtomicBool>) -> bool {
    cancel.load(Ordering::Relaxed)
}

/// 请求带重试：IPFS 这类网关偶尔会中途断开，一个分片失败就整个任务失败；
/// 每个请求最多试 5 次，失败后等 1 秒、2 秒、4 秒、8 秒再试。
/// 返回（响应字节，最终地址）：最终地址是跟随重定向后的，调用方拿它当拼
/// 分片/密钥地址的 base。`referer` 有就当 Referer 发出去。
async fn fetch_bytes(
    client: &reqwest::Client,
    url: &str,
    range: Option<(u64, u64)>,
    referer: Option<&str>,
    cancel: Option<&Arc<AtomicBool>>,
) -> Result<(Vec<u8>, url::Url), String> {
    let mut last_err = String::new();
    for attempt in 1..=5 {
        if cancel.map(|c| is_cancelled(c)).unwrap_or(false) {
            return Err(ERR_CANCELLED.to_string());
        }
        match fetch_bytes_once(client, url, range, referer).await {
            Ok((b, final_url)) => return Ok((b, final_url)),
            Err(e) => {
                last_err = e;
                // 过期错误也不再立刻返回：分片 403 常是 CDN 对并行突发请求的临时限流，
                // 重试几下就能过去（0/372 分片、2 秒就报过期的回归就是这么来的）；
                // 真过期的链接 5 次都失败，最后还是报过期。
                if attempt < 5 {
                    let wait = 1u64 << (attempt - 1); // 1、2、4、8 秒
                    log::warn!("[HLS] 请求失败，第 {attempt}/5 次重试 {url}: {last_err}（{wait} 秒后）");
                    for _ in 0..(wait * 5) {
                        if cancel.map(|c| is_cancelled(c)).unwrap_or(false) {
                            return Err(ERR_CANCELLED.to_string());
                        }
                        tokio::time::sleep(std::time::Duration::from_millis(200)).await;
                    }
                }
            }
        }
    }
    Err(last_err)
}

async fn fetch_bytes_once(
    client: &reqwest::Client,
    url: &str,
    range: Option<(u64, u64)>,
    referer: Option<&str>,
) -> Result<(Vec<u8>, url::Url), String> {
    let mut req = client.get(url);
    // 有些站对不带 Referer 的请求直接回 403（比如 xgplay1 的 svip 前端；
    // Ghost 这种默认不带对头的客户端在这条地址上就是 403，1DM 带对头能下）。
    // Referer 由调用方给：分片/密钥用媒体播放列表地址，播放列表用页面地址或自身 origin。
    if let Some(r) = referer {
        req = req.header("Referer", r);
    }
    if let Some((start, end)) = range {
        req = req.header("Range", format!("bytes={start}-{end}"));
    }
    let resp = req
        .send()
        .await
        .map_err(|e| format!("请求失败 {url}: {e}"))?;
    let status = resp.status();
    // 先判过期：401/403/404/410 就是地址过期了（上游 wants_new_address 的分类），
    // 直接报过期，不再贴 HTTP 状态；外层 fetch_bytes 会照常重试 5 次。
    if is_expired_status(status.as_u16()) {
        return Err(ERR_LINK_EXPIRED.to_string());
    }
    if range.is_some() && status.as_u16() != 206 {
        return Err(format!("请求失败 {url}: 服务器不支持 Range 请求（HTTP {status}）"));
    }
    if !status.is_success() {
        return Err(format!("请求失败 {url}: HTTP {status}"));
    }
    // 最终地址（跟随重定向后）：调用方拿它当拼分片/密钥地址的 base。
    // 播放列表地址本身会重定向（svip.xgplay1.com → xgplay1.dibgrt.com），
    // 分片地址必须按最终地址拼，按原地址拼会去请求那个只做跳转的前端，拿 403。
    let final_url = resp.url().clone();
    resp.bytes()
        .await
        .map(|b| (b.to_vec(), final_url))
        .map_err(|e| format!("读取响应失败 {url}: {e}"))
}

/// 一个 URL 的 origin（scheme + host [+ port]），做播放列表请求的 Referer 默认值。
/// 直接粘贴的 m3u8 没有来源页，用自身的 origin 当 Referer。
fn origin_of(url: &url::Url) -> Option<String> {
    let origin = url.origin().ascii_serialization();
    if origin == "null" || origin.is_empty() {
        None
    } else {
        Some(origin)
    }
}

fn resolve(base: &url::Url, rel: &str) -> Result<url::Url, String> {
    base.join(rel)
        .map_err(|e| format!("解析相对地址失败 {rel}: {e}"))
}

fn parse_iv(hex: &str) -> Result<[u8; 16], String> {
    let h = hex
        .strip_prefix("0x")
        .or_else(|| hex.strip_prefix("0X"))
        .unwrap_or(hex);
    if h.len() != 32 {
        return Err(format!("IV 长度错误（应为 32 个十六进制字符）: {hex}"));
    }
    let bytes = (0..h.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(&h[i..i + 2], 16))
        .collect::<Result<Vec<u8>, _>>()
        .map_err(|_| format!("IV 格式错误: {hex}"))?;
    let mut iv = [0u8; 16];
    iv.copy_from_slice(&bytes);
    Ok(iv)
}

fn seq_iv(seq: u64) -> [u8; 16] {
    // 没有 IV 时按 HLS 规范用 Media Sequence Number 做 IV（128 位大端）。
    let mut iv = [0u8; 16];
    iv[8..].copy_from_slice(&seq.to_be_bytes());
    iv
}

/// 从一段 TS 数据里读第一个视频 PES 包的 PTS（秒），读不到返回 None。
/// 只认视频流（stream_id 0xE0–0xEF），不解析 PAT/PMT：逐个 188 字节包扫描，
/// 找 PUSI=1 且以 00 00 01 开头的 PES 包，从 PES 头里取 PTS（90kHz）。
/// 最多扫前 200 个包——分片开头一般就是关键帧，找不到就当读不到处理。
fn first_video_pts(data: &[u8]) -> Option<f64> {
    let mut off = 0usize;
    let mut scanned = 0usize;
    while off + 188 <= data.len() && scanned < 200 {
        if data[off] != 0x47 {
            off += 1;
            continue;
        }
        scanned += 1;
        let pusi = data[off + 1] & 0x40 != 0;
        let adaptation = (data[off + 3] >> 4) & 0x03;
        let mut payload_off = off + 4;
        if adaptation == 2 || adaptation == 3 {
            if payload_off >= data.len() {
                break;
            }
            let afl = data[payload_off] as usize;
            payload_off += 1 + afl;
        }
        if adaptation != 2
            && pusi
            && payload_off + 14 <= data.len()
            && data[payload_off] == 0x00
            && data[payload_off + 1] == 0x00
            && data[payload_off + 2] == 0x01
        {
            let sid = data[payload_off + 3];
            if (0xE0..=0xEF).contains(&sid) {
                let pts_dts = (data[payload_off + 7] >> 6) & 0x03;
                if pts_dts == 0b10 || pts_dts == 0b11 {
                    let b = &data[payload_off + 9..payload_off + 14];
                    let pts = (((b[0] as u64 >> 1) & 0x07) << 30)
                        | ((b[1] as u64) << 22)
                        | (((b[2] as u64 >> 1) & 0x7F) << 15)
                        | ((b[3] as u64) << 7)
                        | ((b[4] as u64 >> 1) & 0x7F);
                    return Some(pts as f64 / 90000.0);
                }
            }
        }
        off += 188;
    }
    None
}

/// 有些站点的密钥地址返回的是 32 个十六进制字符（ppnix 就是）而不是原始 16 字节，
/// 遇到就转成 16 字节；标准站点直接返回 16 字节的保持原样。
fn normalize_key(b: Vec<u8>) -> Result<Vec<u8>, String> {
    if b.len() == 16 {
        return Ok(b);
    }
    // 注意：32 个十六进制字符的密钥不要按 hex 解码！
    // 实测 ppnix（https://www.ppnix.com/info/m3u8/key）返回 32 位 hex 字符串
    // "ba9bf05693b9fa202d922dd43a08f281"，按 hex 解码成 16 字节去解密，
    // 解出来是乱码；取前 16 个 ASCII 字符（"ba9bf05693b9fa20"）当 AES-128
    // 密钥，解出来 100/100 个 TS 包都有 0x47 同步头，才是对的。
    // 所以这里直接取前 16 个字节。
    if b.len() == 32 && b.iter().all(|c| c.is_ascii_hexdigit()) {
        return Ok(b[..16].to_vec());
    }
    Err(format!(
        "密钥长度错误（应为 16 字节或 32 个十六进制字符）：{} 字节",
        b.len()
    ))
}

fn decrypt_aes128(key: &[u8], iv: &[u8; 16], mut data: Vec<u8>) -> Result<Vec<u8>, String> {
    if key.len() != 16 {
        return Err(format!("密钥长度错误（应为 16 字节）：{} 字节", key.len()));
    }
    let decryptor = Decryptor::<Aes128>::new(key.into(), iv.into());
    decryptor
        .decrypt_padded_vec_mut::<Pkcs7>(&mut data)
        .map_err(|e| format!("AES-128 解密失败: {e}"))
}

/// 一个分片的下载计划（下载前全部算好：地址、Range、解密密钥和 IV）。
struct SegPlan {
    url: String,
    range: Option<(u64, u64)>,
    key: Option<(Vec<u8>, [u8; 16])>,
}

/// PTS 去广告（固定插入的广告）：广告段会把时间戳拉回 0 附近，主内容回来时
/// 时间戳回到主时间线。用“基线 + 已保留分片总时长”算期望时间戳：掉下来超过
/// 5 秒就是广告开始，回到 ±3 秒内就是广告结束。丢弃超过总时长 20% 就停掉
/// 过滤（可能是正片本身多段拼接），后面全留。片头广告无法识别，不在处理范围。
struct PtsAdFilter {
    baseline: Option<f64>,
    kept_secs: f64,
    in_ad: bool,
    discarded_secs: f64,
    disabled: bool,
    total_secs: f64,
}

impl PtsAdFilter {
    /// 返回 true 表示保留该分片，false 表示丢弃（广告）。
    /// pts 为 None（读不到时间戳）时直接保留，不做判断。
    /// 基线只取本次运行的第一个分片：它读不到时间戳就没法建基线，本次不过滤。
    fn classify(&mut self, pts: Option<f64>, duration: f64, is_first: bool) -> bool {
        if self.disabled {
            return true;
        }
        let Some(pts) = pts else {
            if self.in_ad {
                if self.discarded_secs + duration > 0.20 * self.total_secs {
                    self.disabled = true;
                    self.in_ad = false;
                    return true;
                }
                self.discarded_secs += duration;
                return false;
            }
            return true;
        };
        if self.baseline.is_none() {
            if !is_first {
                self.disabled = true;
                return true;
            }
            self.baseline = Some(pts);
        }
        let baseline = self.baseline.unwrap();
        let expected = baseline + self.kept_secs;
        if !self.in_ad && pts < expected - 5.0 {
            self.in_ad = true;
        } else if self.in_ad && (pts - expected).abs() <= 3.0 {
            self.in_ad = false;
        }
        if self.in_ad {
            if self.discarded_secs + duration > 0.20 * self.total_secs {
                self.disabled = true;
                self.in_ad = false;
                log::info!("[HLS] PTS 去广告：丢弃已超总时长 20%，停止过滤，后面全留");
                return true;
            }
            self.discarded_secs += duration;
            log::info!(
                "[HLS] PTS 去广告：跳过广告分片（PTS {:.1}，期望 {:.1}，时长 {:.1} 秒）",
                pts,
                expected,
                duration
            );
            return false;
        }
        true
    }

    /// 该分片已保留进文件时调用，把它的时长计入已保留总时长。
    fn note_kept(&mut self, duration: f64) {
        self.kept_secs += duration;
    }
}

/// 下载一个 m3u8 视频：拉播放列表 → 选清晰度 → 下分片（可解密）→ 合并成 .ts。
///
/// `on_progress(已下字节, 预估总字节, 平均速度 B/s, 已拉取分片数, 总分片数)`，
/// 总字节未知时为 0。
/// `remove_ads` 开时：同一列表再拉一次，两次不一样的分片就是服务器动态
/// 插进去的广告，跳过不下（实测：两次拉取除了 5 个广告分片外完全一样，
/// 广告位置每次都变；两次一致或差异太多时不过滤，全部下载）。
/// `parallel_segments` 是同时下载的分片数（设置里可改，默认 8）。
/// `referer` 是播放列表请求的 Referer（浏览器抓到的给页面地址；直接粘贴的
/// 给 None，里面用播放列表自身的 origin 代替）。分片/密钥请求的 Referer
/// 固定用媒体播放列表地址。User-Agent 由调用方建 client 时设好
/// （mdm_engine::agent::automatic()，浏览器风格）。
pub async fn download_hls(
    client: &reqwest::Client,
    playlist_url: &str,
    out_path: &Path,
    cancel: &Arc<AtomicBool>,
    mut on_progress: impl FnMut(u64, u64, u64, u32, u32),
    remove_ads: bool,
    parallel_segments: usize,
    referer: Option<String>,
) -> Result<(), String> {
    let base = url::Url::parse(playlist_url)
        .map_err(|_| format!("无效的播放列表地址: {playlist_url}"))?;

    // 播放列表请求的 Referer：浏览器抓到的给页面地址，直接粘贴的给 None，
    // 这里用播放列表自身的 origin 代替（有些站对不带对头的请求直接回 403）。
    let playlist_referer: Option<String> = referer.or_else(|| origin_of(&base));

    // 1. 拉播放列表；主播放列表最多再跟一层，选最高码率。
    // 注意用返回的最终地址（跟随重定向后）当 base：播放列表地址本身会重定向
    // （svip.xgplay1.com → xgplay1.dibgrt.com），分片、密钥都按最终地址拼；
    // 按原地址拼会去请求那个只做跳转的前端，拿 403 报过期。
    let (mut playlist, mut current_base) =
        fetch_and_parse(client, &base, playlist_referer.as_deref(), Some(cancel)).await?;
    let mut media_url = current_base.clone();
    let mut bandwidth: Option<u64> = None;
    for _ in 0..2 {
        match playlist {
            Playlist::MasterPlaylist(master) => {
                let variant = master
                    .variants
                    .iter()
                    .filter(|v| !v.is_i_frame)
                    .max_by_key(|v| v.bandwidth)
                    .ok_or_else(|| "主播放列表没有可用的清晰度".to_string())?;
                bandwidth = Some(variant.bandwidth);
                let variant_url = resolve(&current_base, &variant.uri)?;
                log::info!("[HLS] 选清晰度: 码率 {} bps, {}", variant.bandwidth, variant_url);
                // 变体请求的 Referer 用主列表地址；变体地址和后面的分片都按
                // 变体请求的最终地址拼（第二层主列表里的清晰度地址也要按这层拼）。
                let (p, final_url) =
                    fetch_and_parse(client, &variant_url, Some(current_base.as_str()), Some(cancel)).await?;
                media_url = final_url.clone();
                current_base = final_url;
                playlist = p;
            }
            Playlist::MediaPlaylist(_) => break,
        }
    }
    let mut media = match playlist {
        Playlist::MediaPlaylist(m) => m,
        Playlist::MasterPlaylist(_) => {
            return Err("主播放列表嵌套太深，未找到媒体播放列表".to_string());
        }
    };

    if media.segments.is_empty() {
        return Err("播放列表里没有分片".to_string());
    }
    if media.segments.iter().any(|s| s.map.is_some()) {
        return Err("暂不支持 fMP4（EXT-X-MAP）格式的 m3u8".to_string());
    }
    if !media.end_list {
        log::info!("[HLS] 直播播放列表：只下载本次取到的分片");
    }

    // 去广告（设置里开）：同一列表再拉一次，两次不一样的分片就是服务器
    // 动态插进去的广告，跳过不下。两次一致就不过滤；差异太多（超过 10%）
    // 说明列表对不上，也不过滤，全部下载，宁可多下也不错下。
    let mut orig_seqs: Vec<u64> = (0..media.segments.len())
        .map(|i| media.media_sequence + i as u64)
        .collect();
    if remove_ads {
        match fetch_and_parse(client, &media_url, Some(media_url.as_str()), Some(cancel)).await {
            Ok((Playlist::MediaPlaylist(second), _)) => {
                let urls2: HashSet<String> = second
                    .segments
                    .iter()
                    .filter_map(|s| resolve(&media_url, &s.uri).ok().map(|u| u.to_string()))
                    .collect();
                let before = media.segments.len();
                let removed = media
                    .segments
                    .iter()
                    .filter(|s| {
                        resolve(&media_url, &s.uri)
                            .map(|u| !urls2.contains(&u.to_string()))
                            .unwrap_or(false)
                    })
                    .count();
                if removed > 0 && removed * 10 <= before {
                    let mut idx = 0usize;
                    media.segments.retain(|s| {
                        let keep = resolve(&media_url, &s.uri)
                            .map(|u| urls2.contains(&u.to_string()))
                            .unwrap_or(true);
                        if !keep {
                            orig_seqs[idx] = u64::MAX;
                        }
                        idx += 1;
                        keep
                    });
                    orig_seqs.retain(|&seq| seq != u64::MAX);
                    log::info!("[HLS] 去广告：跳过 {removed} 个广告分片（共 {before} 个）");
                } else if removed > 0 {
                    // 差异太多说明两次列表对不上：不动原来的列表，全部下载。
                    log::info!("[HLS] 去广告：差异太多（{removed}/{before}），不过滤，全部下载");
                } else {
                    log::info!("[HLS] 去广告：两次列表一致，没有广告分片");
                }
            }
            Ok((_, _)) => {
                log::info!("[HLS] 去广告：第二次拉取不是媒体播放列表，不过滤");
            }
            Err(e) => {
                log::info!("[HLS] 去广告：第二次拉取失败（{e}），不过滤");
            }
        }
    }

    // 去广告之三（discontinuity 短块）：有些站把广告固定写死在列表里，
    // 两次拉取完全一致，对比法失效；但广告段被两个 #EXT-X-DISCONTINUITY
    // 夹着且总时长很短（实测 kkys03/svip：10 分、30 分处各 2 个分片约
    // 30 秒），正片的 discontinuity 是单个的编码切换点。规则：两个标记
    // 之间总时长 <60 秒的块判定为广告，跳过不下。首尾块不判（片头广告
    // 和片尾内容分不清，宁可留着）。与两次对比法、PTS 法并行，任一命中
    // 就跳过；orig_seqs 同步删，AES 按原序号算 IV 不受影响。
    if remove_ads {
        let n = media.segments.len();
        let mut drop = vec![false; n];
        let mut block_start: Option<usize> = None;
        for i in 0..n {
            if media.segments[i].discontinuity {
                if let Some(start) = block_start {
                    let block_secs: f32 =
                        media.segments[start..i].iter().map(|s| s.duration).sum();
                    if start > 0 && block_secs < 60.0 {
                        for d in drop.iter_mut().take(i).skip(start) {
                            *d = true;
                        }
                    }
                }
                block_start = Some(i);
            }
        }
        let removed = drop.iter().filter(|&&d| d).count();
        if removed > 0 && removed * 10 <= n {
            let mut idx = 0usize;
            media.segments.retain(|_| {
                let keep = !drop[idx];
                if !keep {
                    orig_seqs[idx] = u64::MAX;
                }
                idx += 1;
                keep
            });
            orig_seqs.retain(|&seq| seq != u64::MAX);
            log::info!("[HLS] 去广告（discontinuity 短块）：跳过 {removed} 个广告分片（共 {n} 个）");
        } else if removed > 0 {
            log::info!("[HLS] 去广告（discontinuity 短块）：命中太多（{removed}/{n}），不过滤");
        }
    }

    // 预估总大小：码率 × 总时长 / 8；没有码率信息时总大小未知（传 0）。
    let total_duration: f32 = media.segments.iter().map(|s| s.duration).sum();
    let total_bytes: u64 = bandwidth
        .map(|b| (b as f64 * total_duration as f64 / 8.0) as u64)
        .unwrap_or(0);
    log::info!(
        "[HLS] 分片 {} 个，总时长 {:.0} 秒，预估 {} 字节",
        media.segments.len(),
        total_duration,
        total_bytes
    );

    // 每个分片之前的累计时长（cumulative[i] = 前 i 个分片的时长和），
    // PTS 去广告续传时用它恢复“已保留分片总时长”。
    let mut cumulative: Vec<f64> = Vec::with_capacity(media.segments.len() + 1);
    cumulative.push(0.0);
    for seg in media.segments.iter() {
        let last = *cumulative.last().unwrap();
        cumulative.push(last + seg.duration as f64);
    }

    // 2. 算好每个分片的下载计划：地址、Range（无 offset 时接着上一个）、密钥只取一次。
    //    按 HLS 规矩，一个 #EXT-X-KEY 管它后面所有分片，直到出现新的 KEY 或 METHOD=NONE，
    //    所以要把密钥往后带：分片自己带了密钥就用它的并记住，没带就沿用记住的。
    //    （之前只认分片自己带的密钥，解析器只给第一个分片带密钥时，后面的分片
    //    会按密文原文写进文件，任务还显示 COMPLETED——ppnix 就是这么坏的。）
    let mut key_cache: HashMap<String, Vec<u8>> = HashMap::new();
    let mut range_end: HashMap<String, u64> = HashMap::new();
    // 当前生效的密钥：(密钥字节, 标签里显式给的 IV；没有就是 None，表示按分片序号算)。
    // None 表示当前没有加密（还没见过 KEY，或刚见过 METHOD=NONE）。
    let mut current_key: Option<(Vec<u8>, Option<[u8; 16]>)> = None;
    let mut plans: Vec<SegPlan> = Vec::with_capacity(media.segments.len());
    for (i, seg) in media.segments.iter().enumerate() {
        let url = resolve(&media_url, &seg.uri)?;
        let range = match &seg.byte_range {
            Some(br) => {
                if br.length == 0 {
                    return Err("BYTERANGE 长度不能为 0".to_string());
                }
                let start = br
                    .offset
                    .unwrap_or_else(|| range_end.get(&url.to_string()).copied().unwrap_or(0));
                let end = start
                    .checked_add(br.length - 1)
                    .ok_or_else(|| "BYTERANGE 范围溢出".to_string())?;
                range_end.insert(url.to_string(), start + br.length);
                Some((start, end))
            }
            None => None,
        };
        // 分片声明了密钥就更新当前密钥（换密钥、中途变明文都在这里处理）。
        if let Some(k) = &seg.key {
            match k.method {
                KeyMethod::AES128 => {
                    let key_uri = k
                        .uri
                        .clone()
                        .ok_or_else(|| "AES-128 未给出密钥地址".to_string())?;
                    let key_url = resolve(&media_url, &key_uri)?.to_string();
                    let key_bytes = match key_cache.get(&key_url) {
                        Some(b) => b.clone(),
                        None => {
                            let (b, _) = fetch_bytes(
                                client,
                                &key_url,
                                None,
                                Some(media_url.as_str()),
                                Some(cancel),
                            )
                            .await?;
                            let b = normalize_key(b)?;
                            key_cache.insert(key_url, b.clone());
                            b
                        }
                    };
                    let explicit_iv = match &k.iv {
                        Some(hex) => Some(parse_iv(hex)?),
                        None => None,
                    };
                    current_key = Some((key_bytes, explicit_iv));
                }
                KeyMethod::None => {
                    current_key = None;
                }
                _ => return Err("不支持的加密方式（只支持 AES-128）".to_string()),
            }
        }
        // 没声明密钥的分片沿用当前密钥；IV 有显式的就用显式的，没有按分片序号算。
        let key = match &current_key {
            Some((key_bytes, explicit_iv)) => {
                let seq = orig_seqs[i];
                let iv = match explicit_iv {
                    Some(iv) => *iv,
                    None => seq_iv(seq),
                };
                Some((key_bytes.clone(), iv))
            }
            None => None,
        };
        plans.push(SegPlan {
            url: url.to_string(),
            range,
            key,
        });
    }

    // 3. 断点续传：上次失败/取消后，输出文件和进度文件都还在，
    //    从上次写完的分片继续，不用从头再下。没有进度文件时从头开始。
    let progress_file = progress_path(out_path);
    let mut start_idx = 0usize;
    let mut downloaded: u64 = 0;
    // PTS 去广告的续传状态：首个分片的时间戳基线、已丢弃的广告总时长。
    // 旧进度文件没有这两行时按没有处理（续传时若缺基线，PTS 过滤会停掉）。
    let mut baseline_pts: Option<f64> = None;
    let mut discarded_secs: f64 = 0.0;
    if let Ok(txt) = std::fs::read_to_string(&progress_file) {
        let mut lines = txt.lines();
        let url_ok = lines.next() == Some(playlist_url);
        let count_ok = lines
            .next()
            .and_then(|s| s.trim().parse::<usize>().ok())
            == Some(plans.len());
        if url_ok && count_ok {
            if let Some(Ok(n)) = lines.next().map(|s| s.trim().parse::<usize>()) {
                // 第 4、5 行（新版才有）：时间戳基线、已丢弃的广告总时长。
                if let Some(b) = lines.next().and_then(|s| s.trim().parse::<f64>().ok()) {
                    baseline_pts = Some(b);
                }
                if let Some(d) = lines.next().and_then(|s| s.trim().parse::<f64>().ok()) {
                    discarded_secs = d;
                }
                if n >= plans.len() {
                    // 上次已全部写完，只差收尾：直接算完成。
                    let _ = std::fs::remove_file(&progress_file);
                    return Ok(());
                }
                if n > 0 {
                    if let Ok(meta) = std::fs::metadata(out_path) {
                        if meta.len() > 0 {
                            start_idx = n;
                            downloaded = meta.len();
                            log::info!(
                                "[HLS] 断点续传：从第 {}/{} 分片继续（已有 {} 字节）",
                                n,
                                plans.len(),
                                downloaded
                            );
                        }
                    }
                }
            }
        }
    }
    if start_idx == 0 {
        let _ = std::fs::remove_file(&progress_file);
    }
    let mut out = if start_idx > 0 {
        OpenOptions::new()
            .create(true)
            .append(true)
            .open(out_path)
            .await
            .map_err(|e| format!("打开输出文件失败: {e}"))?
    } else {
        File::create(out_path)
            .await
            .map_err(|e| format!("创建输出文件失败: {e}"))?
    };
    let started = Instant::now();
    let resume_base = downloaded; // 续传时已有字节不计入本次速度

    // 续传进来时先报一次进度：任务行立刻显示已拉取的分片数，不用等下一个分片写完。
    on_progress(
        downloaded,
        total_bytes,
        0,
        start_idx as u32,
        plans.len() as u32,
    );

    // PTS 去广告的状态：基线（首个分片的时间戳）+ 已保留分片总时长。
    // 续传时从进度文件恢复基线和已丢时长；旧进度文件没有基线时，
    // 本次续传停掉 PTS 过滤（宁可留着广告也不错删正片）。
    let mut pts_filter = PtsAdFilter {
        baseline: baseline_pts,
        kept_secs: if start_idx == 0 {
            0.0
        } else {
            (cumulative[start_idx] - discarded_secs).max(0.0)
        },
        in_ad: false,
        discarded_secs,
        disabled: start_idx > 0 && baseline_pts.is_none(),
        total_secs: total_duration as f64,
    };

    // 分片请求的 Referer：媒体播放列表地址（最终地址，重定向后）。
    let media_url_str = media_url.to_string();

    // 流水线提速：parallel_segments 个连接一直满着，一个分片下完立刻上下一个，
    // 不用等整组都下完；先到的分片先缓存，按顺序写文件（.ts 必须按顺序拼）。
    // 原来是 8 个一组 join_all，一组里最慢的那个拖住整组，其他连接干等。
    // 并发数为 0 会一个分片也下不下来，这里至少按 1 算（调用方也会 clamp）。
    let parallel_segments = parallel_segments.max(1);
    let mut set = tokio::task::JoinSet::new();
    let mut next_to_fetch = start_idx;
    let mut next_to_write = start_idx;
    let mut buffered: HashMap<usize, (Vec<u8>, Option<f64>)> = HashMap::new();
    while next_to_write < plans.len() {
        // 有空位就补上下一个分片，保持 parallel_segments 个连接满着。
        while set.len() < parallel_segments && next_to_fetch < plans.len() {
            let idx = next_to_fetch;
            next_to_fetch += 1;
            let plan = &plans[idx];
            let client = client.clone();
            let url = plan.url.clone();
            let range = plan.range;
            let key = plan.key.clone();
            let want_pts = remove_ads;
            let seg_referer = media_url_str.clone();
            let seg_cancel = Arc::clone(cancel);
            set.spawn(async move {
                let (mut data, _) = fetch_bytes(
                    &client,
                    &url,
                    range,
                    Some(seg_referer.as_str()),
                    Some(&seg_cancel),
                )
                .await?;
                if let Some((key_bytes, iv)) = key {
                    data = decrypt_aes128(&key_bytes, &iv, data)?;
                }
                let pts = if want_pts { first_video_pts(&data) } else { None };
                Ok::<(usize, Vec<u8>, Option<f64>), String>((idx, data, pts))
            });
        }
        if is_cancelled(cancel) {
            let _ = out.flush().await;
            if next_to_write > start_idx {
                let _ = tokio::fs::write(
                    &progress_file,
                    format!(
                        "{}\n{}\n{}\n{}\n{}",
                        playlist_url,
                        plans.len(),
                        next_to_write,
                        pts_filter.baseline.map(|b| b.to_string()).unwrap_or_default(),
                        pts_filter.discarded_secs
                    ),
                )
                .await;
            }
            return Err(ERR_CANCELLED.to_string());
        }
        match set.join_next().await {
            Some(Ok(Ok((idx, data, pts)))) => {
                buffered.insert(idx, (data, pts));
                // 按顺序写出所有能写的分片。
                while let Some((data, pts)) = buffered.remove(&next_to_write) {
                    if is_cancelled(cancel) {
                        let _ = out.flush().await;
                        if next_to_write > start_idx {
                            let _ = tokio::fs::write(
                                &progress_file,
                                format!(
                                    "{}\n{}\n{}\n{}\n{}",
                                    playlist_url,
                                    plans.len(),
                                    next_to_write,
                                    pts_filter.baseline.map(|b| b.to_string()).unwrap_or_default(),
                                    pts_filter.discarded_secs
                                ),
                            )
                            .await;
                        }
                        return Err(ERR_CANCELLED.to_string());
                    }
                    // PTS 去广告（只在开了去广告时）：时间戳突然掉回 0 附近
                    // 就是固定广告段，时间戳回到主时间线就是广告结束。
                    // 读不到时间戳的分片直接保留，不做判断。
                    let seg_duration = media.segments[next_to_write].duration as f64;
                    let keep = if remove_ads {
                        pts_filter.classify(pts, seg_duration, next_to_write == start_idx)
                    } else {
                        true
                    };
                    if keep {
                        out.write_all(&data)
                            .await
                            .map_err(|e| format!("写入文件失败: {e}"))?;
                        downloaded += data.len() as u64;
                        pts_filter.note_kept(seg_duration);
                    }
                    next_to_write += 1;
                    let elapsed = started.elapsed().as_secs_f64().max(0.1);
                    // 总大小：主播放列表给了码率时用“码率×总时长”；直接贴媒体列表
                    // 没有码率时，用“已下字节÷已下分片×总分片”估算——分片大小越均匀
                    // 估得越准，越到后面越准；还没下完任何分片时传 0 表示未知。
                    let est_total = if total_bytes > 0 {
                        total_bytes
                    } else if next_to_write > 0 {
                        downloaded * plans.len() as u64 / next_to_write as u64
                    } else {
                        0
                    };
                    on_progress(
                        downloaded,
                        est_total,
                        ((downloaded - resume_base) as f64 / elapsed) as u64,
                        next_to_write as u32,
                        plans.len() as u32,
                    );
                    // 每写完 parallel_segments 个或全部写完时记一次进度：这次失败的话，下次从这里继续。
                    // 进度文件共 5 行：地址、分片总数、已处理分片数、PTS 基线、已丢广告总时长。
                    if next_to_write % parallel_segments == 0 || next_to_write == plans.len() {
                        let _ = tokio::fs::write(
                            &progress_file,
                            format!(
                                "{}\n{}\n{}\n{}\n{}",
                                playlist_url,
                                plans.len(),
                                next_to_write,
                                pts_filter
                                    .baseline
                                    .map(|b| b.to_string())
                                    .unwrap_or_default(),
                                pts_filter.discarded_secs
                            ),
                        )
                        .await;
                        log::info!(
                            "[HLS] 已写 {} / {} 分片（{} 字节）",
                            next_to_write,
                            plans.len(),
                            downloaded
                        );
                    }
                }
            }
            Some(Ok(Err(e))) => {
                let _ = out.flush().await;
                if next_to_write > start_idx {
                    let _ = tokio::fs::write(
                        &progress_file,
                        format!(
                            "{}\n{}\n{}\n{}\n{}",
                            playlist_url,
                            plans.len(),
                            next_to_write,
                            pts_filter.baseline.map(|b| b.to_string()).unwrap_or_default(),
                            pts_filter.discarded_secs
                        ),
                    )
                    .await;
                }
                return Err(e);
            }
            Some(Err(e)) => {
                let _ = out.flush().await;
                if next_to_write > start_idx {
                    let _ = tokio::fs::write(
                        &progress_file,
                        format!(
                            "{}\n{}\n{}\n{}\n{}",
                            playlist_url,
                            plans.len(),
                            next_to_write,
                            pts_filter.baseline.map(|b| b.to_string()).unwrap_or_default(),
                            pts_filter.discarded_secs
                        ),
                    )
                    .await;
                }
                return Err(format!("分片任务异常: {e}"));
            }
            None => break,
        }
    }

    out.flush()
        .await
        .map_err(|e| format!("写入文件失败: {e}"))?;
    let _ = std::fs::remove_file(&progress_file);
    log::info!("[HLS] 完成: {} 字节 -> {:?}", downloaded, out_path);
    Ok(())
}

async fn fetch_and_parse(
    client: &reqwest::Client,
    url: &url::Url,
    referer: Option<&str>,
    cancel: Option<&Arc<AtomicBool>>,
) -> Result<(Playlist, url::Url), String> {
    let (bytes, final_url) = fetch_bytes(client, url.as_str(), None, referer, cancel).await?;
    let playlist =
        m3u8_rs::parse_playlist_res(&bytes).map_err(|e| format!("解析播放列表失败 {url}: {e}"))?;
    Ok((playlist, final_url))
}
