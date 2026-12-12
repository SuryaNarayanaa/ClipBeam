declare module 'mp4box' {
  export class DataStream {
    static BIG_ENDIAN: boolean;
    buffer: ArrayBuffer;
    position: number;
    constructor(buffer?: ArrayBuffer, offset?: number, endianness?: boolean);
  }
  export function createFile(): any;
}
