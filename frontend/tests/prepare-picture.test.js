import { afterEach, describe, expect, it, vi } from 'vitest';
import { MAX_BYTES, preparePicture } from '../src/utils/picture';

// jsdom has no working canvas, so the browser pieces are stood in for here: what is checked is
// the size the picture is drawn at, the format asked for, and what happens when it is too big.
function fakeBrowser({ width, height, sizes }) {
  const drawn = {};
  const qualities = [];
  vi.stubGlobal('createImageBitmap', vi.fn(async () => ({ width, height, close: vi.fn() })));
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockImplementation(function () {
    return {
      fillRect: vi.fn(),
      drawImage: (_bitmap, _x, _y, w, h) => Object.assign(drawn, { w, h, canvas: [this.width, this.height] }),
    };
  });
  vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation((done, type, quality) => {
    qualities.push([type, quality]);
    const size = sizes[qualities.length - 1];
    done(size === null ? null : { size, arrayBuffer: async () => new Uint8Array([0xff, 0xd8, 0xff, 0xe0]).buffer });
  });
  return { drawn, qualities };
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('getting a picture ready for upload', () => {
  const file = new File(['x'], 'mango.heic');

  it('shrinks a large photo to 1200 pixels on its long side and sends it as a JPEG', async () => {
    const { drawn, qualities } = fakeBrowser({ width: 4000, height: 3000, sizes: [250_000] });

    expect(await preparePicture(file)).toBe('/9j/4A=='); // the four bytes above, as base64
    expect(drawn).toEqual({ w: 1200, h: 900, canvas: [1200, 900] });
    expect(qualities).toEqual([['image/jpeg', 0.85]]);
    expect(createImageBitmap).toHaveBeenCalledWith(file, { imageOrientation: 'from-image' }); // the right way up
  });

  it('keeps a tall photo’s shape and never enlarges a small one', async () => {
    const tall = fakeBrowser({ width: 1500, height: 3000, sizes: [100_000] });
    await preparePicture(file);
    expect(tall.drawn.canvas).toEqual([600, 1200]);
    vi.restoreAllMocks();

    const small = fakeBrowser({ width: 640, height: 480, sizes: [40_000] });
    await preparePicture(file);
    expect(small.drawn.canvas).toEqual([640, 480]);
  });

  it('compresses harder when the result is over the upload limit', async () => {
    const { qualities } = fakeBrowser({ width: 1200, height: 1200, sizes: [MAX_BYTES + 1, MAX_BYTES] });
    await preparePicture(file);
    expect(qualities.map(([, quality]) => quality)).toEqual([0.85, 0.7]);
  });

  it('says so when a picture cannot be made small enough, or cannot be read at all', async () => {
    fakeBrowser({ width: 1200, height: 1200, sizes: [2_000_000, 1_500_000, 1_200_000] });
    await expect(preparePicture(file)).rejects.toThrow('"mango.heic" couldn\'t be prepared for upload');
    vi.restoreAllMocks();

    fakeBrowser({ width: 1, height: 1, sizes: [null] });
    await expect(preparePicture(file)).rejects.toThrow("couldn't be prepared for upload");

    vi.stubGlobal('createImageBitmap', vi.fn(async () => Promise.reject(new Error('not an image'))));
    await expect(preparePicture(new File(['x'], 'notes.txt'))).rejects.toThrow('"notes.txt" isn\'t a picture this browser can read');
  });
});
