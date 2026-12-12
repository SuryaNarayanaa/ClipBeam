// Fast zero-reencode browser MP4 remuxer for Reddit separate H.264 video + AAC audio tracks.
// Lazily imported ONLY when a Reddit post has separate audio (~60 KB gzipped vs 32 MB ffmpeg.wasm).

import * as MP4Box from 'mp4box';
import { ArrayBufferTarget, Muxer } from 'mp4-muxer';

interface DemuxedSample {
  data: Uint8Array;
  cts: number;
  dts: number;
  duration: number;
  timescale: number;
  isSync: boolean;
}

interface DemuxedTrack {
  id: number;
  timescale: number;
  width?: number;
  height?: number;
  sampleRate?: number;
  channelCount?: number;
  description?: Uint8Array;
  samples: DemuxedSample[];
}

function serializeBoxPayload(box: unknown): Uint8Array | undefined {
  if (!box || typeof (box as { write?: unknown }).write !== 'function') return undefined;
  const stream = new MP4Box.DataStream(undefined, 0, MP4Box.DataStream.BIG_ENDIAN);
  (box as { write: (s: unknown) => void }).write(stream);
  // Strip 8-byte box header (size + fourCC) to get raw avcC / esds descriptor bytes.
  const full = new Uint8Array(stream.buffer, 0, stream.position);
  return full.byteLength > 8 ? full.slice(8) : undefined;
}

function extractAacAudioSpecificConfig(esdsBox: unknown): Uint8Array | undefined {
  // mp4box parses esds -> esd.descs[0].descs[0].data (AudioSpecificConfig, typically 2 bytes)
  const esd = (esdsBox as { esd?: { descs?: Array<{ descs?: Array<{ data?: Uint8Array }> }> } })?.esd;
  if (esd?.descs) {
    for (const d of esd.descs) {
      if (d?.descs) {
        for (const sub of d.descs) {
          if (sub?.data && sub.data.byteLength >= 2) {
            return new Uint8Array(sub.data);
          }
        }
      }
    }
  }
  return undefined;
}

function demuxMp4(buffer: ArrayBuffer, kind: 'video' | 'audio'): Promise<DemuxedTrack> {
  return new Promise((resolve, reject) => {
    const file = MP4Box.createFile();
    let trackInfo: DemuxedTrack | null = null;
    const samples: DemuxedSample[] = [];
    let settled = false;

    const finish = () => {
      if (settled) return;
      settled = true;
      if (!trackInfo || samples.length === 0) {
        reject(new Error(`No ${kind} samples extracted`));
        return;
      }
      trackInfo.samples = samples;
      resolve(trackInfo);
    };

    file.onError = (e: string) => {
      if (!settled) {
        settled = true;
        reject(new Error(e));
      }
    };

    file.onReady = (info: {
      videoTracks: Array<{ id: number; timescale: number; video?: { width: number; height: number } }>;
      audioTracks: Array<{
        id: number;
        timescale: number;
        audio?: { sample_rate: number; channel_count: number };
      }>;
    }) => {
      const list = kind === 'video' ? info.videoTracks : info.audioTracks;
      if (!list || list.length === 0) {
        settled = true;
        reject(new Error(`Missing ${kind} track`));
        return;
      }
      const t = list[0];
      const trak = file.getTrackById(t.id);
      const entry = trak?.mdia?.minf?.stbl?.stsd?.entries?.[0];

      let description: Uint8Array | undefined;
      if (kind === 'video') {
        description = serializeBoxPayload(entry?.avcC);
      } else {
        description = extractAacAudioSpecificConfig(entry?.esds);
      }

      trackInfo = {
        id: t.id,
        timescale: t.timescale,
        width: kind === 'video' ? (t as { video?: { width: number } }).video?.width : undefined,
        height: kind === 'video' ? (t as { video?: { height: number } }).video?.height : undefined,
        sampleRate: kind === 'audio' ? (t as { audio?: { sample_rate: number } }).audio?.sample_rate : undefined,
        channelCount: kind === 'audio' ? (t as { audio?: { channel_count: number } }).audio?.channel_count : undefined,
        description,
        samples: [],
      };

      file.setExtractionOptions(t.id, null, { nbSamples: 100_000 });
      file.start();
    };

    file.onSamples = (
      _id: number,
      _user: unknown,
      chunk: Array<{
        data: Uint8Array;
        cts: number;
        dts: number;
        duration: number;
        timescale: number;
        is_sync: boolean;
      }>,
    ) => {
      for (const s of chunk) {
        samples.push({
          data: s.data,
          cts: s.cts,
          dts: s.dts,
          duration: s.duration,
          timescale: s.timescale,
          isSync: s.is_sync,
        });
      }
    };

    const mp4Buf = buffer.slice(0) as ArrayBuffer & { fileStart: number };
    mp4Buf.fileStart = 0;
    file.appendBuffer(mp4Buf);
    file.flush();
    finish();
  });
}

export async function muxRedditMp4(
  videoBuffer: ArrayBuffer,
  audioBuffer: ArrayBuffer,
): Promise<Uint8Array> {
  const [video, audio] = await Promise.all([
    demuxMp4(videoBuffer, 'video'),
    demuxMp4(audioBuffer, 'audio'),
  ]);

  if (!video.width || !video.height || !video.description) {
    throw new Error('Missing H.264 video track configuration');
  }

  const target = new ArrayBufferTarget();
  const muxer = new Muxer({
    target,
    fastStart: 'in-memory',
    firstTimestampBehavior: 'offset',
    video: {
      codec: 'avc',
      width: video.width,
      height: video.height,
    },
    audio: {
      codec: 'aac',
      numberOfChannels: audio.channelCount || 2,
      sampleRate: audio.sampleRate || 48000,
    },
  });

  for (let i = 0; i < video.samples.length; i++) {
    const s = video.samples[i];
    const ctsUs = Math.round((s.cts / s.timescale) * 1_000_000);
    const dtsUs = Math.round((s.dts / s.timescale) * 1_000_000);
    const durUs = Math.round((s.duration / s.timescale) * 1_000_000);
    muxer.addVideoChunkRaw(
      s.data,
      s.isSync ? 'key' : 'delta',
      ctsUs,
      durUs,
      i === 0 ? { decoderConfig: { codec: 'avc1.4d401f', description: video.description } } : undefined,
      ctsUs - dtsUs,
    );
  }

  for (let i = 0; i < audio.samples.length; i++) {
    const s = audio.samples[i];
    const tsUs = Math.round((s.cts / s.timescale) * 1_000_000);
    const durUs = Math.round((s.duration / s.timescale) * 1_000_000);
    muxer.addAudioChunkRaw(
      s.data,
      'key',
      tsUs,
      durUs,
      i === 0 && audio.description
        ? {
            decoderConfig: {
              codec: 'mp4a.40.2',
              numberOfChannels: audio.channelCount || 2,
              sampleRate: audio.sampleRate || 48000,
              description: audio.description,
            },
          }
        : undefined,
    );
  }

  muxer.finalize();
  return new Uint8Array(target.buffer);
}
