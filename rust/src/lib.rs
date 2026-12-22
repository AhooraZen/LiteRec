use jni::objects::{JClass, JIntArray, JShortArray};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;

const CONTAINER_OVERHEAD: f64 = 1.02;
const MIN_ESTIMATED_BITRATE_BPS: i32 = 400_000;
const MAX_ESTIMATED_BITRATE_BPS: i32 = 25_000_000;
const MIN_COMPRESSOR_BITRATE_BPS: i32 = 150_000;
const MAX_COMPRESSOR_BITRATE_BPS: i32 = 30_000_000;
const HEVC_EFFICIENCY_FACTOR: f64 = 0.62;
const SOFT_CLIP_KNEE: f32 = 0.75;
const SOFT_CLIP_HEADROOM: f32 = 1.0 - SOFT_CLIP_KNEE;

/// Fast C1-continuous rational soft-clipping limiter.
/// Unity gain below knee (`0.75`), smooth asymptote toward `±1.0` above.
#[inline]
fn soft_clip(sample: f32) -> f32 {
    if !sample.is_finite() {
        return 0.0;
    }
    let abs = sample.abs();
    if abs <= SOFT_CLIP_KNEE {
        sample
    } else {
        let excess = abs - SOFT_CLIP_KNEE;
        let limited =
            SOFT_CLIP_KNEE + SOFT_CLIP_HEADROOM * (excess / (excess + SOFT_CLIP_HEADROOM));
        limited.copysign(sample)
    }
}

/// Mix two PCM-16 streams with per-channel gain and soft-clipping limiter.
pub fn mix_pcm16(
    internal_buf: &[i16],
    mic_buf: &[i16],
    internal_gain: f32,
    mic_gain: f32,
    out_buf: &mut [i16],
    length: usize,
) {
    let count = length
        .min(internal_buf.len())
        .min(mic_buf.len())
        .min(out_buf.len());
    let i_gain = if internal_gain.is_finite() {
        internal_gain
    } else {
        0.0
    };
    let m_gain = if mic_gain.is_finite() { mic_gain } else { 0.0 };

    for ((&internal, &mic), out) in internal_buf[..count]
        .iter()
        .zip(&mic_buf[..count])
        .zip(&mut out_buf[..count])
    {
        let mixed = (f32::from(internal) * i_gain + f32::from(mic) * m_gain) / 32_768.0;
        let clipped = soft_clip(mixed);
        *out = (clipped * 32_767.0).round().clamp(-32_768.0, 32_767.0) as i16;
    }
}

/// Perceptual bits-per-pixel bitrate estimate tuned for screen recordings.
/// `codec_id`: `0 = HEVC/H.265`, `1 = AVC/H.264`.
/// `quality_level`: `0 = Ultra Saver`, `1 = Balanced`, `2 = Crisp`, `3 = High`.
pub fn estimate_bitrate_bps(
    width: i32,
    height: i32,
    fps: i32,
    codec_id: i32,
    quality_level: i32,
) -> i32 {
    let w = f64::from(width.max(1));
    let h = f64::from(height.max(1));
    let safe_fps = f64::from(fps.clamp(1, 240));

    let base_bpp = match quality_level.clamp(0, 3) {
        0 => 0.022,
        1 => 0.038,
        2 => 0.062,
        _ => 0.095,
    };
    let codec_factor = if codec_id == 0 {
        HEVC_EFFICIENCY_FACTOR
    } else {
        1.0
    };
    let fps_scale = (safe_fps / 30.0).powf(0.75);
    let raw_bps = w * h * 30.0 * base_bpp * codec_factor * fps_scale;

    if !raw_bps.is_finite() {
        return MIN_ESTIMATED_BITRATE_BPS;
    }
    raw_bps.round().clamp(
        f64::from(MIN_ESTIMATED_BITRATE_BPS),
        f64::from(MAX_ESTIMATED_BITRATE_BPS),
    ) as i32
}

/// Solves target video bitrate (bps) for desired file size accounting for audio and ~2% container overhead.
pub fn solve_compressor_bitrate(
    duration_ms: i64,
    target_bytes: i64,
    audio_bps: i32,
    _width: i32,
    _height: i32,
    _fps: i32,
    _codec_id: i32,
) -> i32 {
    if duration_ms <= 0 || target_bytes <= 0 {
        return MIN_COMPRESSOR_BITRATE_BPS;
    }

    let duration_sec = duration_ms as f64 / 1_000.0;
    let usable_bits = (target_bytes as f64 / CONTAINER_OVERHEAD) * 8.0;
    let total_bps = usable_bits / duration_sec;
    let video_bps = total_bps - f64::from(audio_bps.max(0));

    if !video_bps.is_finite() {
        return MIN_COMPRESSOR_BITRATE_BPS;
    }
    video_bps.round().clamp(
        f64::from(MIN_COMPRESSOR_BITRATE_BPS),
        f64::from(MAX_COMPRESSOR_BITRATE_BPS),
    ) as i32
}

/// Estimates bytes per minute including ~2% MP4 container overhead.
pub fn estimate_size_bytes_per_min(video_bps: i32, audio_bps: i32) -> i64 {
    let total_bps = f64::from(video_bps.max(0)) + f64::from(audio_bps.max(0));
    let payload_bytes = total_bps * 60.0 / 8.0;
    (payload_bytes * CONTAINER_OVERHEAD).round() as i64
}

/// Rounds `value` to nearest multiple of `block_size` (minimum `block_size`).
pub fn align_dimension(value: i32, block_size: i32) -> i32 {
    if block_size <= 0 {
        return value.max(1);
    }
    if value <= block_size {
        return block_size;
    }
    let block = i64::from(block_size);
    let rounded = ((i64::from(value) + block / 2) / block) * block;
    rounded.clamp(block, i64::from(i32::MAX)) as i32
}

/// Plans macroblock-aligned output dimensions and a safe bitrate floor.
/// Returns `[out_w, out_h, safe_bps]`, auto-downscaling when `target_bps` falls below the BPP floor.
pub fn plan_safe_transcode(
    src_w: i32,
    src_h: i32,
    scale_percent: i32,
    fps: i32,
    codec_id: i32,
    target_bps: i32,
    min_short_side: i32,
) -> [i32; 3] {
    let base_w = f64::from(src_w.max(1));
    let base_h = f64::from(src_h.max(1));
    let scale = f64::from(scale_percent.clamp(25, 100)) / 100.0;
    let mut out_w = align_dimension((base_w * scale).round() as i32, 16);
    let mut out_h = align_dimension((base_h * scale).round() as i32, 16);

    let safe_fps = f64::from(fps.max(1));
    let min_bpp = if codec_id == 0 { 0.024 } else { 0.042 };
    let min_safe_bps = |w: i32, h: i32| -> i32 {
        (f64::from(w) * f64::from(h) * safe_fps * min_bpp).round() as i32
    };
    let min_side = min_short_side.max(16);

    for step in [0.85_f64, 0.72, 0.60] {
        if target_bps >= min_safe_bps(out_w, out_h) {
            break;
        }
        let cand_w = align_dimension((base_w * scale * step).round() as i32, 16);
        let cand_h = align_dimension((base_h * scale * step).round() as i32, 16);
        if cand_w.min(cand_h) < min_side {
            break;
        }
        out_w = cand_w;
        out_h = cand_h;
    }

    let safe_bps = target_bps
        .max(min_safe_bps(out_w, out_h))
        .clamp(MIN_COMPRESSOR_BITRATE_BPS, MAX_COMPRESSOR_BITRATE_BPS);
    [out_w, out_h, safe_bps]
}

#[no_mangle]
pub extern "system" fn Java_com_ahoura_literec_core_NativeCore_mixPcm16Native(
    env: JNIEnv,
    _class: JClass,
    internal_buf: JShortArray,
    mic_buf: JShortArray,
    internal_gain: jfloat,
    mic_gain: jfloat,
    out_buf: JShortArray,
    length: jint,
) {
    if length <= 0 {
        return;
    }
    let (Ok(internal_len), Ok(mic_len), Ok(out_len)) = (
        env.get_array_length(&internal_buf),
        env.get_array_length(&mic_buf),
        env.get_array_length(&out_buf),
    ) else {
        return;
    };
    let count = length.min(internal_len).min(mic_len).min(out_len);
    if count <= 0 {
        return;
    }
    let n = count as usize;
    let mut internal_tmp = vec![0i16; n];
    let mut mic_tmp = vec![0i16; n];
    let mut out_tmp = vec![0i16; n];

    if env
        .get_short_array_region(&internal_buf, 0, &mut internal_tmp)
        .is_err()
        || env
            .get_short_array_region(&mic_buf, 0, &mut mic_tmp)
            .is_err()
    {
        return;
    }

    mix_pcm16(
        &internal_tmp,
        &mic_tmp,
        internal_gain,
        mic_gain,
        &mut out_tmp,
        n,
    );

    if env.set_short_array_region(&out_buf, 0, &out_tmp).is_err() {
        // Pending JNI exception (if any) stays on env for caller.
    }
}

#[no_mangle]
pub extern "system" fn Java_com_ahoura_literec_core_NativeCore_estimateBitrateBpsNative(
    _env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    fps: jint,
    codec_id: jint,
    quality_level: jint,
) -> jint {
    estimate_bitrate_bps(width, height, fps, codec_id, quality_level)
}

#[no_mangle]
pub extern "system" fn Java_com_ahoura_literec_core_NativeCore_solveCompressorBitrateNative(
    _env: JNIEnv,
    _class: JClass,
    duration_ms: jlong,
    target_bytes: jlong,
    audio_bps: jint,
    width: jint,
    height: jint,
    fps: jint,
    codec_id: jint,
) -> jint {
    solve_compressor_bitrate(
        duration_ms,
        target_bytes,
        audio_bps,
        width,
        height,
        fps,
        codec_id,
    )
}

#[no_mangle]
pub extern "system" fn Java_com_ahoura_literec_core_NativeCore_estimateSizeBytesPerMinNative(
    _env: JNIEnv,
    _class: JClass,
    video_bps: jint,
    audio_bps: jint,
) -> jlong {
    estimate_size_bytes_per_min(video_bps, audio_bps)
}

#[no_mangle]
pub extern "system" fn Java_com_ahoura_literec_core_NativeCore_alignDimensionNative(
    _env: JNIEnv,
    _class: JClass,
    value: jint,
    block_size: jint,
) -> jint {
    align_dimension(value, block_size)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)] // Fixed by JNI method signature for planSafeTranscodeNative.
pub extern "system" fn Java_com_ahoura_literec_core_NativeCore_planSafeTranscodeNative(
    env: JNIEnv,
    _class: JClass,
    src_w: jint,
    src_h: jint,
    scale_percent: jint,
    fps: jint,
    codec_id: jint,
    target_bps: jint,
    min_short_side: jint,
    out_params: JIntArray,
) {
    let Ok(len) = env.get_array_length(&out_params) else {
        return;
    };
    if len < 3 {
        return;
    }
    let plan = plan_safe_transcode(
        src_w,
        src_h,
        scale_percent,
        fps,
        codec_id,
        target_bps,
        min_short_side,
    );
    if env.set_int_array_region(&out_params, 0, &plan).is_err() {
        // Pending JNI exception (if any) stays on env for caller.
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mix_silence_produces_silence() {
        let internal = [0i16; 8];
        let mic = [0i16; 8];
        let mut out = [123i16; 8];
        mix_pcm16(&internal, &mic, 1.0, 1.0, &mut out, 8);
        assert_eq!(out, [0i16; 8]);
    }

    #[test]
    fn mix_unity_gain_linear_below_knee() {
        let internal = [10_000i16, -10_000, 5_000];
        let mic = [5_000i16, -5_000, -5_000];
        let mut out = [0i16; 3];
        mix_pcm16(&internal, &mic, 1.0, 1.0, &mut out, 3);
        assert!((out[0] - 15_000).abs() <= 1);
        assert!((out[1] + 15_000).abs() <= 1);
        assert_eq!(out[2], 0);
    }

    #[test]
    fn mix_soft_clip_bounds_extreme_peaks() {
        let internal = [i16::MAX, i16::MIN, i16::MAX];
        let mic = [i16::MAX, i16::MIN, i16::MAX];
        let mut out = [0i16; 3];
        mix_pcm16(&internal, &mic, 4.0, 4.0, &mut out, 3);
        assert!(out[0] > 30_000 && out[0] < i16::MAX);
        assert!(out[1] < -30_000 && out[1] > i16::MIN);
        assert_eq!(out[0], out[2]);
    }

    #[test]
    fn mix_handles_non_finite_gain_and_short_slice() {
        let internal = [10_000i16; 2];
        let mic = [10_000i16; 4];
        let mut out = [99i16; 4];
        mix_pcm16(&internal, &mic, f32::NAN, f32::INFINITY, &mut out, 10);
        assert_eq!(&out[..2], &[0, 0]);
        assert_eq!(&out[2..], &[99, 99]);
    }

    #[test]
    fn estimate_bitrate_hevc_lower_than_avc() {
        for q in 0..=3 {
            let hevc = estimate_bitrate_bps(1080, 1920, 60, 0, q);
            let avc = estimate_bitrate_bps(1080, 1920, 60, 1, q);
            assert!(
                hevc < avc,
                "expected HEVC ({hevc}) < AVC ({avc}) at quality {q}"
            );
        }
    }

    #[test]
    fn estimate_bitrate_monotonic_with_quality_and_clamped() {
        let mut prev = 0;
        for q in 0..=3 {
            let bps = estimate_bitrate_bps(1080, 2400, 60, 1, q);
            assert!(bps > prev);
            prev = bps;
        }
        assert_eq!(
            estimate_bitrate_bps(100, 100, 1, 0, 0),
            MIN_ESTIMATED_BITRATE_BPS
        );
        assert_eq!(
            estimate_bitrate_bps(7680, 4320, 120, 1, 3),
            MAX_ESTIMATED_BITRATE_BPS
        );
    }

    #[test]
    fn compressor_solver_matches_size_estimator() {
        let duration_ms = 60_000i64;
        let target_bytes = 25_000_000i64;
        let audio_bps = 128_000;
        let video_bps =
            solve_compressor_bitrate(duration_ms, target_bytes, audio_bps, 1080, 1920, 30, 0);
        let estimated = estimate_size_bytes_per_min(video_bps, audio_bps);
        let diff_ratio = ((estimated - target_bytes).abs() as f64) / (target_bytes as f64);
        assert!(
            diff_ratio < 0.001,
            "estimated {estimated} too far from target {target_bytes}"
        );
    }

    #[test]
    fn compressor_solver_clamps_bounds() {
        assert_eq!(
            solve_compressor_bitrate(0, 10_000_000, 128_000, 1080, 1920, 30, 0),
            MIN_COMPRESSOR_BITRATE_BPS
        );
        assert_eq!(
            solve_compressor_bitrate(60_000, 100, 128_000, 1080, 1920, 30, 0),
            MIN_COMPRESSOR_BITRATE_BPS
        );
        assert_eq!(
            solve_compressor_bitrate(1_000, 1_000_000_000, 128_000, 1080, 1920, 30, 0),
            MAX_COMPRESSOR_BITRATE_BPS
        );
    }

    #[test]
    fn estimate_size_includes_overhead() {
        // 8 Mbps total for 60s = 60,000,000 bytes payload; +2% = 61,200,000 bytes.
        assert_eq!(estimate_size_bytes_per_min(7_872_000, 128_000), 61_200_000);
        assert_eq!(estimate_size_bytes_per_min(-100, -100), 0);
    }

    #[test]
    fn align_dimension_edge_cases() {
        assert_eq!(align_dimension(0, 16), 16);
        assert_eq!(align_dimension(-10, 16), 16);
        assert_eq!(align_dimension(16, 16), 16);
        assert_eq!(align_dimension(23, 16), 16);
        assert_eq!(align_dimension(24, 16), 32);
        assert_eq!(align_dimension(1080, 16), 1088);
        assert_eq!(align_dimension(1920, 16), 1920);
        assert_eq!(align_dimension(1080, 0), 1080);
        assert_eq!(align_dimension(-5, 0), 1);
    }

    #[test]
    fn plan_safe_transcode_passthrough() {
        let plan = plan_safe_transcode(1080, 1920, 100, 30, 0, 5_000_000, 384);
        assert_eq!(plan, [1088, 1920, 5_000_000]);
    }

    #[test]
    fn plan_safe_transcode_auto_downscales_and_clamps_floor() {
        let [w, h, bps] = plan_safe_transcode(1080, 1920, 100, 30, 0, 300_000, 384);
        assert_eq!(w % 16, 0);
        assert_eq!(h % 16, 0);
        assert!(w < 1088 && h < 1920);
        let expected_floor = (f64::from(w) * f64::from(h) * 30.0 * 0.024).round() as i32;
        assert_eq!(bps, expected_floor);
        assert!(bps > 300_000);
    }

    #[test]
    fn plan_safe_transcode_respects_min_short_side() {
        let [w, h, bps] = plan_safe_transcode(720, 1280, 100, 60, 1, 100_000, 540);
        assert_eq!(w % 16, 0);
        assert_eq!(h % 16, 0);
        assert!(w.min(h) >= 540);
        let expected_floor = (f64::from(w) * f64::from(h) * 60.0 * 0.042).round() as i32;
        assert_eq!(bps, expected_floor);
    }

    #[test]
    fn plan_safe_transcode_aligns_and_clamps_scale() {
        let [w, h, bps] = plan_safe_transcode(1079, 2399, 10, 30, 0, 50_000_000, 100);
        assert_eq!(w, align_dimension((1079.0_f64 * 0.25).round() as i32, 16));
        assert_eq!(h, align_dimension((2399.0_f64 * 0.25).round() as i32, 16));
        assert_eq!(bps, MAX_COMPRESSOR_BITRATE_BPS);
    }
}
