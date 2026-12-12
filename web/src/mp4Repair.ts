// In-place MP4 ctts box header repair (fixes Twitter-vork flags=1 malformed box for Android/Safari/WhatsApp).
// Zero-copy, operates directly on the downloaded Uint8Array in < 1 ms.

const CONTAINERS = new Set(['moov', 'trak', 'mdia', 'minf', 'stbl']);

function fourCC(bytes: Uint8Array, offset: number): string {
  return String.fromCharCode(bytes[offset], bytes[offset + 1], bytes[offset + 2], bytes[offset + 3]);
}

export function repairMp4Ctts(bytes: Uint8Array): boolean {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  return repairBoxes(bytes, view, 0, bytes.byteLength, 0);
}

function repairBoxes(bytes: Uint8Array, view: DataView, start: number, end: number, depth: number): boolean {
  if (depth > 8) return false;
  let modified = false;
  let pos = start;
  while (pos + 8 <= end) {
    let size = view.getUint32(pos, false);
    const type = fourCC(bytes, pos + 4);
    let headerSize = 8;
    if (size === 1) {
      if (pos + 16 > end) break;
      const hi = view.getUint32(pos + 8, false);
      const lo = view.getUint32(pos + 12, false);
      size = hi * 4294967296 + lo;
      headerSize = 16;
    } else if (size === 0) {
      size = end - pos;
    }
    if (size < headerSize || pos + size > end) break;

    const payloadStart = pos + headerSize;
    const boxEnd = pos + size;
    if (CONTAINERS.has(type)) {
      if (repairBoxes(bytes, view, payloadStart, boxEnd, depth + 1)) modified = true;
    } else if (type === 'ctts') {
      if (repairCtts(view, payloadStart, boxEnd)) modified = true;
    }
    pos = boxEnd;
  }
  return modified;
}

function repairCtts(view: DataView, start: number, end: number): boolean {
  if (end - start < 8) return false;
  const versionAndFlags = view.getUint32(start, false);
  const version = (versionAndFlags >>> 24) & 0xff;
  const flags = versionAndFlags & 0x00ffffff;
  if (flags === 0 && (version === 0 || version === 1)) return false;

  const entryCount = view.getUint32(start + 4, false);
  if (entryCount * 8 > end - (start + 8)) return false;

  let hasNegative = false;
  for (let i = 0; i < entryCount; i++) {
    const sampleOffset = view.getInt32(start + 8 + i * 8 + 4, false);
    if (sampleOffset < 0) {
      hasNegative = true;
      break;
    }
  }
  view.setUint32(start, hasNegative ? 0x01000000 : 0x00000000, false);
  return true;
}
