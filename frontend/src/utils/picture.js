// Gets a picture ready for upload. Phone photos are several megabytes and far larger than a shop
// page needs, so each one is shrunk in the browser first: quicker to upload, quicker for shoppers
// to load. The server checks what arrives; this is for speed, not for safety.

/** The longest side of an uploaded picture, in pixels. */
export const MAX_EDGE = 1200;

/** The server's size limit for one picture (PictureFile.MAX_BYTES). */
export const MAX_BYTES = 1_000_000;

// A 1200-pixel JPEG is normally 100–400 KB. If an unusually detailed one is over the limit, it is
// compressed harder until it fits.
const QUALITIES = [0.85, 0.7, 0.5];

/** Shrinks an image file to a JPEG and returns it as base64 text, ready to send to the API. */
export async function preparePicture(file) {
  let bitmap;
  try {
    // 'from-image' turns the picture the right way up when a phone stored it rotated.
    bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' });
  } catch {
    throw new Error(`"${file.name}" isn't a picture this browser can read. Try a JPEG or PNG file.`);
  }
  const scale = Math.min(1, MAX_EDGE / Math.max(bitmap.width, bitmap.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(bitmap.width * scale));
  canvas.height = Math.max(1, Math.round(bitmap.height * scale));
  const context = canvas.getContext('2d');
  context.fillStyle = '#ffffff'; // JPEG has no transparency: see-through areas become white
  context.fillRect(0, 0, canvas.width, canvas.height);
  context.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
  bitmap.close?.();

  for (const quality of QUALITIES) {
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality));
    if (!blob) break;
    if (blob.size <= MAX_BYTES) return toBase64(new Uint8Array(await blob.arrayBuffer()));
  }
  throw new Error(`"${file.name}" couldn't be prepared for upload. Try another picture.`);
}

function toBase64(bytes) {
  let text = '';
  for (let i = 0; i < bytes.length; i += 0x8000) text += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(text);
}
