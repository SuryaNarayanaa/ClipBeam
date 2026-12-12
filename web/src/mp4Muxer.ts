// Fast zero-reencode browser MP4 remuxer & audio extractor (mp4box + mp4-muxer).
// Supports:
// 1. muxMp4(video, audio): combines separate H.264 MP4 video + AAC M4A audio (Reddit, YouTube, DASH)
// 2. extractAudioFromMp4(mp4): losslessly extracts AAC audio track -> standalone .m4a
// 3. remuxFmp4Segments(init, segments): assembles fMP4 HLS segments into a clean fast-start .mp4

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
  const full = new Uint8Array(stream.buffer, 0, stream.position);
  return full.byteLength > 8 ? full.slice(8) : undefined;
}

function extractAacAudioSpecificConfig(esdsBox: unknown): Uint8Array | undefined {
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

function demuxTracks(
  buffers: ArrayBuffer[],
  wantVideo: boolean,
  wantAudio: boolean,
): Promise<{ video: DemuxedTrack | null; audio: DemuxedTrack | null }> {
  return new Promise((resolve, reject) => {
    const file = MP4Box.createFile();
    let videoInfo: DemuxedTrack | null = null;
    let audioInfo: DemuxedTrack | null = null;
    let settled = false;

    const finish = () => {
      if (settled) return;
      settled = true;
      resolve({ video: videoInfo, audio: audioInfo });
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
      if (wantVideo && info.videoTracks && info.videoTracks.length > 0) {
        const t = info.videoTracks[0];
        const trak = file.getTrackById(t.id);
        const entry = trak?.mdia?.minf?.stbl?.stsd?.entries?.[0];
        videoInfo = {
          id: t.id,
          timescale: t.timescale,
          width: t.video?.width,
          height: t.video?.height,
          description: serializeBoxPayload(entry?.avcC),
          samples: [],
        };
        file.setExtractionOptions(t.id, null, { nbSamples: 200_000 });
      }
      if (wantAudio && info.audioTracks && info.audioTracks.length > 0) {
        const t = info.audioTracks[0];
        const trak = file.getTrackById(t.id);
        const entry = trak?.mdia?.minf?.stbl?.stsd?.entries?.[0];
        audioInfo = {
          id: t.id,
          timescale: t.timescale,
          sampleRate: t.audio?.sample_rate,
          channelCount: t.audio?.channel_count,
          description: extractAacAudioSpecificConfig(entry?.esds),
          samples: [],
        };
        file.setExtractionOptions(t.id, null, { nbSamples: 200_000 });
      }
      file.start();
    };

    file.onSamples = (
      id: number,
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
      const target = videoInfo && id === videoInfo.id ? videoInfo : audioInfo && id === audioInfo.id ? audioInfo : null;
      if (!target) return;
      for (const s of chunk) {
        target.samples.push({
          data: s.data,
          cts: s.cts,
          dts: s.dts,
          duration: s.duration,
          timescale: s.timescale,
          isSync: s.is_sync,
        });
      }
    };

    let offset = 0;
    for (const buf of buffers) {
      const copy = buf.slice(0) as ArrayBuffer & { fileStart: number };
      copy.fileStart = offset;
      offset += copy.byteLength;
      file.appendBuffer(copy);
    }
    file.flush();
    finish();
  });
}

function buildMp4(video: DemuxedTrack | null, audio: DemuxedTrack | null): Uint8Array {
  const hasVideo = !!(video && video.samples.length > 0 && video.width && video.height && video.description);
  const hasAudio = !!(audio && audio.samples.length > 0);
  if (!hasVideo && !hasAudio) {
    throw new Error('No compatible H.264 or AAC tracks found');
  }

  const target = new ArrayBufferTarget();
  const muxer = new Muxer({
    target,
    fastStart: 'in-memory',
    firstTimestampBehavior: 'offset',
    video: hasVideo
      ? {
          codec: 'avc',
          width: video!.width!,
          height: video!.height!,
        }
      : undefined,
    audio: hasAudio
      ? {
          codec: 'aac',
          numberOfChannels: audio!.channelCount || 2,
          sampleRate: audio!.sampleRate || 48000,
        }
      : undefined,
  });

  if (hasVideo && video) {
    for (let i = 0; i < video.samples.length; i++) {
      const s = video.samples[i];
      const ctsUs = Math.round((s.cts / s.timescale) * 1_000_000);
      const dtsUs = Math.round((s.dts / s.timescale) * 1_000_000);
      const durUs = Math.max(1, Math.round((s.duration / s.timescale) * 1_000_000));
      muxer.addVideoChunkRaw(
        s.data,
        s.isSync ? 'key' : 'delta',
        ctsUs,
        durUs,
        i === 0 ? { decoderConfig: { codec: 'avc1.4d401f', description: video.description } } : undefined,
        ctsUs - dtsUs,
      );
    }
  }

  if (hasAudio && audio) {
    for (let i = 0; i < audio.samples.length; i++) {
      const s = audio.samples[i];
      const tsUs = Math.round((s.cts / s.timescale) * 1_000_000);
      const durUs = Math.max(1, Math.round((s.duration / s.timescale) * 1_000_000));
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
  }

  muxer.finalize();
  return new Uint8Array(target.buffer);
}

export async function muxMp4(
  videoBuffer: ArrayBuffer,
  audioBuffer: ArrayBuffer,
): Promise<Uint8Array> {
  const [vRes, aRes] = await Promise.all([
    demuxTracks([videoBuffer], true, false),
    demuxTracks([audioBuffer], false, true),
  ]);
  if (!vRes.video || !vRes.video.width || !vRes.video.height || !vRes.video.description) {
    throw new Error('Missing H.264 video track configuration');
  }
  return buildMp4(vRes.video, aRes.audio);
}

export async function extractAudioFromMp4(mp4Buffer: ArrayBuffer): Promise<Uint8Array> {
  const { audio } = await demuxTracks([mp4Buffer], false, true);
  if (!audio || audio.samples.length === 0) {
    throw new Error('This video does not contain an AAC audio track.');
  }
  return buildMp4(null, audio);
}

export async function remuxFmp4Segments(
  buffers: ArrayBuffer[],
  audioOnly = false,
): Promise<Uint8Array> {
  const { video, audio } = await demuxTracks(buffers, !audioOnly, true);
  return buildMp4(audioOnly ? null : video, audio);
}
