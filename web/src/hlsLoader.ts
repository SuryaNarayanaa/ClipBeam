// Lightweight browser HLS (.m3u8) fetcher & zero-FFmpeg remuxer to MP4/M4A.
// Supports both fMP4 (#EXT-X-MAP + .m4s) and MPEG-TS (.ts H.264 + ADTS AAC) playlists.

import { ArrayBufferTarget, Muxer } from 'mp4-muxer';
import type { FormatPreference, Platform } from '../lib/postlink';
import { muxMp4, remuxFmp4Segments } from './mp4Muxer';

const MAX_BYTES = 64 * 1024 * 1024;
const ADTS_SAMPLE_RATES = [
  96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
];

interface HlsVariant {
  url: string;
  bandwidth: number;
  width: number;
  height: number;
  audioGroup?: string;
}

export interface ParsedMediaPlaylist {
  initUrl: string | null;
  segments: string[];
}

function proxyUrl(rawUrl: string, platform: Platform): string {
  const qs = new URLSearchParams({ url: rawUrl, platform });
  return `/api/stream?${qs.toString()}`;
}

function parseAttrMap(line: string): Record<string, string> {
  const out: Record<string, string> = {};
  const idx = line.indexOf(':');
  if (idx < 0) return out;
  const rest = line.slice(idx + 1);
  const re = /([A-Z0-9-]+)=("[^"]*"|[^,]*)/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(rest)) !== null) {
    out[m[1]] = m[2].replace(/^"|"$/g, '');
  }
  return out;
}

export function pickHlsVariant(
  masterText: string,
  baseUrl: string,
  format: FormatPreference,
): { videoPlaylistUrl: string; audioPlaylistUrl: string | null; width?: number; height?: number } | null {
  const lines = masterText.split(/\r?\n/).map((l) => l.trim());
  const audioGroups = new Map<string, string>();
  const variants: HlsVariant[] = [];

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (line.startsWith('#EXT-X-MEDIA:')) {
      const attrs = parseAttrMap(line);
      const groupId = attrs['GROUP-ID'];
      if (attrs.TYPE === 'AUDIO' && groupId && attrs.URI) {
        try {
          const resolved = new URL(attrs.URI, baseUrl).toString();
          if (!audioGroups.has(groupId) || attrs.DEFAULT === 'YES') {
            audioGroups.set(groupId, resolved);
          }
        } catch {
          // ignore malformed URI
        }
      }
    } else if (line.startsWith('#EXT-X-STREAM-INF:')) {
      const attrs = parseAttrMap(line);
      let nextUri = '';
      for (let j = i + 1; j < lines.length; j++) {
        if (lines[j] && !lines[j].startsWith('#')) {
          nextUri = lines[j];
          break;
        }
      }
      if (!nextUri) continue;
      let resolved: string;
      try {
        resolved = new URL(nextUri, baseUrl).toString();
      } catch {
        continue;
      }
      const resParts = (attrs.RESOLUTION || '').split('x');
      const width = Number(resParts[0]) || 0;
      const height = Number(resParts[1]) || 0;
      const bandwidth = Number(attrs.BANDWIDTH) || 0;
      variants.push({ url: resolved, bandwidth, width, height, audioGroup: attrs.AUDIO });
    }
  }

  if (variants.length === 0) return null;
  let best720: HlsVariant | null = null;
  let bestAny: HlsVariant | null = null;
  for (const v of variants) {
    const shortSide = v.width > 0 && v.height > 0 ? Math.min(v.width, v.height) : v.height;
    if (shortSide <= 720 && (!best720 || v.bandwidth > best720.bandwidth)) best720 = v;
    if (!bestAny || v.bandwidth > bestAny.bandwidth) bestAny = v;
  }
  const chosen = format === 'hd' ? (bestAny ?? best720)! : (best720 ?? bestAny)!;
  const audioPlaylistUrl = chosen.audioGroup ? (audioGroups.get(chosen.audioGroup) ?? null) : null;
  return {
    videoPlaylistUrl: chosen.url,
    audioPlaylistUrl,
    width: chosen.width || undefined,
    height: chosen.height || undefined,
  };
}

export function parseMediaPlaylist(text: string, baseUrl: string): ParsedMediaPlaylist {
  const lines = text.split(/\r?\n/).map((l) => l.trim());
  let initUrl: string | null = null;
  const segments: string[] = [];

  for (const line of lines) {
    if (!line) continue;
    if (line.startsWith('#EXT-X-MAP:')) {
      const attrs = parseAttrMap(line);
      if (attrs.URI) {
        try {
          initUrl = new URL(attrs.URI, baseUrl).toString();
        } catch {
          // ignore
        }
      }
    } else if (!line.startsWith('#')) {
      try {
        segments.push(new URL(line, baseUrl).toString());
      } catch {
        // ignore
      }
    }
  }
  return { initUrl, segments };
}

async function fetchTextViaProxy(rawUrl: string, platform: Platform, signal: AbortSignal): Promise<string> {
  const res = await fetch(proxyUrl(rawUrl, platform), { signal });
  if (!res.ok) throw new Error(`HLS playlist fetch failed (HTTP ${res.status})`);
  return res.text();
}

async function downloadSegments(
  urls: string[],
  platform: Platform,
  signal: AbortSignal,
  onProgress: (done: number, total: number) => void,
): Promise<ArrayBuffer[]> {
  const out: ArrayBuffer[] = new Array(urls.length);
  let totalBytes = 0;
  let completed = 0;
  const concurrency = 4;
  let cursor = 0;

  async function worker() {
    while (cursor < urls.length) {
      const idx = cursor++;
      const res = await fetch(proxyUrl(urls[idx], platform), { signal });
      if (!res.ok) throw new Error(`HLS segment failed (HTTP ${res.status})`);
      const buf = await res.arrayBuffer();
      totalBytes += buf.byteLength;
      if (totalBytes > MAX_BYTES) throw new Error('Stream exceeds 64 MiB limit');
      out[idx] = buf;
      completed++;
      onProgress(completed, urls.length);
    }
  }

  await Promise.all(Array.from({ length: Math.min(concurrency, urls.length) }, () => worker()));
  return out;
}

export async function downloadAndRemuxHls(
  playlistUrl: string,
  platform: Platform,
  format: FormatPreference,
  signal: AbortSignal,
  onProgress: (pct: number) => void,
  hintWidth?: number,
  hintHeight?: number,
): Promise<{ bytes: Uint8Array; mimeType: string; ext: string }> {
  const text = await fetchTextViaProxy(playlistUrl, platform, signal);
  let mediaUrl = playlistUrl;
  let audioPlaylistUrl: string | null = null;
  let width = hintWidth;
  let height = hintHeight;
  let mediaText = text;

  if (text.includes('#EXT-X-STREAM-INF')) {
    const picked = pickHlsVariant(text, playlistUrl, format);
    if (!picked) throw new Error('No playable HLS variant found');
    mediaUrl = picked.videoPlaylistUrl;
    audioPlaylistUrl = picked.audioPlaylistUrl;
    width = picked.width ?? width;
    height = picked.height ?? height;
    mediaText = await fetchTextViaProxy(mediaUrl, platform, signal);
  }

  if (mediaText.includes('#EXT-X-KEY:') && !mediaText.includes('METHOD=NONE')) {
    throw new Error('Encrypted HLS streams are not supported.');
  }

  const audioOnly = format === 'audio';
  if (audioOnly && audioPlaylistUrl) {
    const aText = await fetchTextViaProxy(audioPlaylistUrl, platform, signal);
    const aPl = parseMediaPlaylist(aText, audioPlaylistUrl);
    const allUrls = aPl.initUrl ? [aPl.initUrl, ...aPl.segments] : aPl.segments;
    const bufs = await downloadSegments(allUrls, platform, signal, (d, t) => onProgress(Math.round((d / t) * 95)));
    if (aPl.initUrl) {
      const m4a = await remuxFmp4Segments(bufs, true);
      return { bytes: m4a, mimeType: 'audio/mp4', ext: 'm4a' };
    }
    const m4a = remuxMpegTsToMp4(bufs, true, width, height);
    return { bytes: m4a, mimeType: 'audio/mp4', ext: 'm4a' };
  }

  const vPl = parseMediaPlaylist(mediaText, mediaUrl);
  if (vPl.segments.length === 0) throw new Error('HLS playlist contains no segments');

  const vUrls = vPl.initUrl ? [vPl.initUrl, ...vPl.segments] : vPl.segments;
  const vBufs = await downloadSegments(vUrls, platform, signal, (d, t) =>
    onProgress(Math.round((d / t) * (audioPlaylistUrl ? 60 : 95))),
  );

  if (vPl.initUrl) {
    if (audioPlaylistUrl) {
      const aText = await fetchTextViaProxy(audioPlaylistUrl, platform, signal);
      const aPl = parseMediaPlaylist(aText, audioPlaylistUrl);
      const aUrls = aPl.initUrl ? [aPl.initUrl, ...aPl.segments] : aPl.segments;
      const aBufs = await downloadSegments(aUrls, platform, signal, (d, t) =>
        onProgress(60 + Math.round((d / t) * 35)),
      );
      const vCombined = concatBuffers(vBufs);
      const aCombined = concatBuffers(aBufs);
      const mp4 = await muxMp4(vCombined, aCombined);
      return { bytes: mp4, mimeType: 'video/mp4', ext: 'mp4' };
    }
    const bytes = await remuxFmp4Segments(vBufs, audioOnly);
    return { bytes, mimeType: audioOnly ? 'audio/mp4' : 'video/mp4', ext: audioOnly ? 'm4a' : 'mp4' };
  }

  const bytes = remuxMpegTsToMp4(vBufs, audioOnly, width, height);
  return { bytes, mimeType: audioOnly ? 'audio/mp4' : 'video/mp4', ext: audioOnly ? 'm4a' : 'mp4' };
}

function concatBuffers(bufs: ArrayBuffer[]): ArrayBuffer {
  let total = 0;
  for (const b of bufs) total += b.byteLength;
  const out = new Uint8Array(total);
  let off = 0;
  for (const b of bufs) {
    out.set(new Uint8Array(b), off);
    off += b.byteLength;
  }
  return out.buffer;
}

// ---- Minimal MPEG-TS H.264 + ADTS AAC demuxer -> MP4/M4A ----

interface PesPacket {
  pts: number;
  dts: number;
  data: Uint8Array;
}

function readTsTimestamp(buf: Uint8Array, off: number): number {
  const b0 = buf[off];
  const b1 = buf[off + 1];
  const b2 = buf[off + 2];
  const b3 = buf[off + 3];
  const b4 = buf[off + 4];
  return (
    ((b0 & 0x0e) * 536870912) +
    ((b1 << 22) >>> 0) +
    (((b2 & 0xfe) << 14) >>> 0) +
    ((b3 << 7) >>> 0) +
    ((b4 & 0xfe) >>> 1)
  );
}

function splitAnnexBNals(data: Uint8Array): Uint8Array[] {
  const nals: Uint8Array[] = [];
  const len = data.length;
  let i = 0;
  let start = -1;
  while (i + 2 < len) {
    if (data[i] === 0 && data[i + 1] === 0 && (data[i + 2] === 1 || (i + 3 < len && data[i + 2] === 0 && data[i + 3] === 1))) {
      if (start >= 0 && i > start) nals.push(data.subarray(start, i));
      i += data[i + 2] === 1 ? 3 : 4;
      start = i;
    } else {
      i++;
    }
  }
  if (start >= 0 && start < len) nals.push(data.subarray(start, len));
  return nals;
}

function buildAvcC(sps: Uint8Array, pps: Uint8Array): Uint8Array {
  const out = new Uint8Array(11 + sps.length + pps.length);
  out[0] = 1;
  out[1] = sps[1] || 0x4d;
  out[2] = sps[2] || 0x40;
  out[3] = sps[3] || 0x1f;
  out[4] = 0xff;
  out[5] = 0xe1;
  out[6] = (sps.length >> 8) & 0xff;
  out[7] = sps.length & 0xff;
  out.set(sps, 8);
  const ppsOff = 8 + sps.length;
  out[ppsOff] = 1;
  out[ppsOff + 1] = (pps.length >> 8) & 0xff;
  out[ppsOff + 2] = pps.length & 0xff;
  out.set(pps, ppsOff + 3);
  return out;
}

function remuxMpegTsToMp4(
  segments: ArrayBuffer[],
  audioOnly: boolean,
  hintWidth?: number,
  hintHeight?: number,
): Uint8Array {
  let pmtPid = -1;
  let videoPid = -1;
  let audioPid = -1;

  const videoPes: PesPacket[] = [];
  const audioPes: PesPacket[] = [];
  const pending = new Map<number, { chunks: Uint8Array[]; pts: number; dts: number }>();

  const flushPid = (pid: number) => {
    const entry = pending.get(pid);
    if (!entry || entry.chunks.length === 0) return;
    let size = 0;
    for (const c of entry.chunks) size += c.length;
    const merged = new Uint8Array(size);
    let off = 0;
    for (const c of entry.chunks) {
      merged.set(c, off);
      off += c.length;
    }
    const pkt: PesPacket = { pts: entry.pts, dts: entry.dts, data: merged };
    if (pid === videoPid) videoPes.push(pkt);
    else if (pid === audioPid) audioPes.push(pkt);
    pending.delete(pid);
  };

  for (const seg of segments) {
    const data = new Uint8Array(seg);
    for (let pos = 0; pos + 188 <= data.length; pos += 188) {
      if (data[pos] !== 0x47) continue;
      const pusi = (data[pos + 1] & 0x40) !== 0;
      const pid = ((data[pos + 1] & 0x1f) << 8) | data[pos + 2];
      const afc = (data[pos + 3] >> 4) & 0x03;
      let offset = pos + 4;
      if (afc === 2 || afc === 0) continue;
      if (afc === 3) offset += 1 + data[offset];
      if (offset >= pos + 188) continue;

      if (pid === 0) {
        if (pusi) offset += 1 + data[offset];
        if (offset + 12 <= pos + 188) {
          pmtPid = ((data[offset + 10] & 0x1f) << 8) | data[offset + 11];
        }
        continue;
      }
      if (pid === pmtPid && pmtPid > 0) {
        if (pusi) offset += 1 + data[offset];
        if (offset + 12 > pos + 188) continue;
        const sectionLen = ((data[offset + 1] & 0x0f) << 8) | data[offset + 2];
        const progInfoLen = ((data[offset + 10] & 0x0f) << 8) | data[offset + 11];
        let p = offset + 12 + progInfoLen;
        const end = Math.min(pos + 188, offset + 3 + sectionLen - 4);
        while (p + 5 <= end) {
          const streamType = data[p];
          const esPid = ((data[p + 1] & 0x1f) << 8) | data[p + 2];
          const esInfoLen = ((data[p + 3] & 0x0f) << 8) | data[p + 4];
          if (streamType === 0x1b && videoPid < 0) videoPid = esPid;
          else if (streamType === 0x0f && audioPid < 0) audioPid = esPid;
          p += 5 + esInfoLen;
        }
        continue;
      }

      if (pid !== videoPid && pid !== audioPid) continue;
      if (pusi) {
        flushPid(pid);
        if (offset + 9 > pos + 188) continue;
        if (data[offset] !== 0 || data[offset + 1] !== 0 || data[offset + 2] !== 1) continue;
        const flags = data[offset + 7];
        const hdrLen = data[offset + 8];
        let pts = 0;
        let dts = 0;
        if ((flags & 0x80) !== 0 && offset + 14 <= pos + 188) {
          pts = readTsTimestamp(data, offset + 9);
          dts = (flags & 0x40) !== 0 && offset + 19 <= pos + 188 ? readTsTimestamp(data, offset + 14) : pts;
        }
        const payloadStart = offset + 9 + hdrLen;
        const payload = payloadStart < pos + 188 ? data.subarray(payloadStart, pos + 188) : new Uint8Array(0);
        pending.set(pid, { chunks: payload.length ? [payload] : [], pts, dts });
      } else {
        const entry = pending.get(pid);
        if (entry) entry.chunks.push(data.subarray(offset, pos + 188));
      }
    }
  }
  if (videoPid >= 0) flushPid(videoPid);
  if (audioPid >= 0) flushPid(audioPid);

  // Extract H.264 samples + SPS/PPS
  let sps: Uint8Array | null = null;
  let pps: Uint8Array | null = null;
  const videoSamples: Array<{ data: Uint8Array; ptsUs: number; dtsUs: number; isKey: boolean }> = [];

  if (!audioOnly) {
    for (const pkt of videoPes) {
      const nals = splitAnnexBNals(pkt.data);
      const frameNals: Uint8Array[] = [];
      let isKey = false;
      for (const nal of nals) {
        if (nal.length === 0) continue;
        const nalType = nal[0] & 0x1f;
        if (nalType === 7 && !sps) sps = nal;
        else if (nalType === 8 && !pps) pps = nal;
        else if (nalType === 5) {
          isKey = true;
          frameNals.push(nal);
        } else if (nalType === 1 || nalType === 6) {
          frameNals.push(nal);
        }
      }
      if (frameNals.length === 0) continue;
      let total = 0;
      for (const n of frameNals) total += 4 + n.length;
      const avcc = new Uint8Array(total);
      const dv = new DataView(avcc.buffer);
      let off = 0;
      for (const n of frameNals) {
        dv.setUint32(off, n.length, false);
        avcc.set(n, off + 4);
        off += 4 + n.length;
      }
      videoSamples.push({
        data: avcc,
        ptsUs: Math.round((pkt.pts / 90000) * 1_000_000),
        dtsUs: Math.round((pkt.dts / 90000) * 1_000_000),
        isKey,
      });
    }
  }

  // Extract ADTS AAC frames
  let sampleRate = 48000;
  let channels = 2;
  let asc: Uint8Array | undefined;
  const audioFrames: Array<{ data: Uint8Array; tsUs: number; durUs: number }> = [];

  for (const pkt of audioPes) {
    const buf = pkt.data;
    let p = 0;
    let frameIndex = 0;
    const baseTsUs = Math.round((pkt.pts / 90000) * 1_000_000);
    while (p + 7 <= buf.length) {
      if (buf[p] !== 0xff || (buf[p + 1] & 0xf0) !== 0xf0) {
        p++;
        continue;
      }
      const noCrc = (buf[p + 1] & 0x01) !== 0;
      const profile = ((buf[p + 2] >> 6) & 0x03) + 1;
      const srIdx = (buf[p + 2] >> 2) & 0x0f;
      const chCfg = ((buf[p + 2] & 0x01) << 2) | ((buf[p + 3] >> 6) & 0x03);
      const frameLen = ((buf[p + 3] & 0x03) << 11) | (buf[p + 4] << 3) | ((buf[p + 5] >> 5) & 0x07);
      const hdrSize = noCrc ? 7 : 9;
      if (frameLen <= hdrSize || p + frameLen > buf.length) break;
      sampleRate = ADTS_SAMPLE_RATES[srIdx] || 48000;
      channels = chCfg || 2;
      if (!asc) {
        const b0 = ((profile << 3) | (srIdx >> 1)) & 0xff;
        const b1 = (((srIdx & 1) << 7) | (channels << 3)) & 0xff;
        asc = new Uint8Array([b0, b1]);
      }
      const durUs = Math.round((1024 / sampleRate) * 1_000_000);
      audioFrames.push({
        data: buf.subarray(p + hdrSize, p + frameLen),
        tsUs: baseTsUs + frameIndex * durUs,
        durUs,
      });
      frameIndex++;
      p += frameLen;
    }
  }

  const hasVideo = !audioOnly && videoSamples.length > 0 && sps !== null && pps !== null;
  const hasAudio = audioFrames.length > 0;
  if (!hasVideo && !hasAudio) {
    throw new Error('Could not demux HLS MPEG-TS stream');
  }

  const target = new ArrayBufferTarget();
  const muxer = new Muxer({
    target,
    fastStart: 'in-memory',
    firstTimestampBehavior: 'offset',
    video: hasVideo
      ? { codec: 'avc', width: hintWidth || 1280, height: hintHeight || 720 }
      : undefined,
    audio: hasAudio
      ? { codec: 'aac', numberOfChannels: channels, sampleRate }
      : undefined,
  });

  if (hasVideo && sps && pps) {
    const avcC = buildAvcC(sps, pps);
    for (let i = 0; i < videoSamples.length; i++) {
      const cur = videoSamples[i];
      const next = videoSamples[i + 1];
      const durUs = next && next.dtsUs > cur.dtsUs ? next.dtsUs - cur.dtsUs : 33333;
      muxer.addVideoChunkRaw(
        cur.data,
        cur.isKey ? 'key' : 'delta',
        cur.ptsUs,
        durUs,
        i === 0 ? { decoderConfig: { codec: 'avc1.4d401f', description: avcC } } : undefined,
        cur.ptsUs - cur.dtsUs,
      );
    }
  }

  if (hasAudio) {
    for (let i = 0; i < audioFrames.length; i++) {
      const f = audioFrames[i];
      muxer.addAudioChunkRaw(
        f.data,
        'key',
        f.tsUs,
        f.durUs,
        i === 0 && asc
          ? { decoderConfig: { codec: 'mp4a.40.2', numberOfChannels: channels, sampleRate, description: asc } }
          : undefined,
      );
    }
  }

  muxer.finalize();
  return new Uint8Array(target.buffer);
}
