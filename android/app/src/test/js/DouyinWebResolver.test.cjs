const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { test } = require('node:test');

// Run the actual browser extraction script with deterministic page/player fixtures.
const source = fs.readFileSync(path.join(__dirname, '../../main/java/com/su/downloader/engine/DouyinWebResolver.kt'), 'utf8');
const script = source.split('internal fun playerDataScript(allowDomFallback: Boolean): String = """')[1]
  .split('""".trimIndent()')[0]
  .replace('${if (allowDomFallback) "true" else "false"}', 'true');
const id = '7123456789012345678';
const image = { displayImage: { urlList: ['https://example.com/1.jpg'] } };
const video = { bitRateList: [{ playAddr: { urlList: ['https://example.com/video.mp4'] }, width: 1080, height: 1920 }] };

function extract({ info, router, render, pathname = `/video/${id}`, dom = [] } = {}) {
  const result = vm.runInNewContext(script, {
    window: { player: { config: { awemeInfo: info } }, _ROUTER_DATA: router },
    location: { href: `https://www.douyin.com${pathname}`, pathname: pathname.split('?')[0] },
    document: {
      title: 'Fixture',
      getElementById: () => render ? { textContent: encodeURIComponent(JSON.stringify(render)) } : null,
      querySelectorAll: () => dom,
    },
  });
  return result ? JSON.parse(result) : null;
}

test('slideshow video is subordinate to original browser images', () => {
  const result = extract({ info: { awemeId: id, video, images: [image] } });
  assert.equal(result.mediaKind, 'gallery');
  assert.equal(result.detail.images.length, 1);
  assert.equal(result.videos, undefined);
});

test('Live-photo browser data retains image and motion clip together', () => {
  const result = extract({ info: { awemeId: id, video, imagePostInfo: { images: [{ ...image, video }] } } });
  assert.equal(result.mediaKind, 'gallery');
  assert.deepEqual(result.detail.images[0].video, video);
});

test('empty images do not hide imagePostInfo resources', () => {
  assert.equal(extract({ info: { awemeId: id, images: [], imagePostInfo: { images: [image] } } }).mediaKind, 'gallery');
});

test('hydrated detail wins over player slideshow formats', () => {
  const result = extract({ info: { awemeId: id, video }, router: { loaderData: { detail: { aweme_id: id, images: [image] } } } });
  assert.equal(result.mediaKind, 'gallery');
});

test('encoded RENDER_DATA resources are read for the requested work', () => {
  assert.equal(extract({ render: { detail: { aweme_id: id, images: [image] } } }).mediaKind, 'gallery');
});

test('note pages cannot fall back to DOM video or Live clips', () => {
  assert.equal(extract({ pathname: `/note/${id}`, info: { awemeId: id, video }, dom: [{ currentSrc: 'https://example.com/live.mp4' }] }), null);
});

test('recommended player cannot supply DOM video for a different work', () => {
  assert.equal(extract({ info: { awemeId: '7999999999999999999', video }, dom: [{ currentSrc: 'https://example.com/other.mp4' }] }), null);
});

test('ordinary video continues to expose portrait formats', () => {
  const result = extract({ info: { awemeId: id, video } });
  assert.equal(result.id, id);
  assert.equal(result.videos[0].height, 1920);
});

test('empty photo metadata does not block an ordinary video', () => {
  const result = extract({ info: { awemeId: id, video, images: [], imagePostInfo: { images: [] } } });
  assert.equal(result.videos[0].height, 1920);
});

test('ordinary video DOM fallback remains available', () => {
  const result = extract({ dom: [{ currentSrc: 'https://example.com/video.mp4', videoWidth: 1080, videoHeight: 1920, duration: 12 }] });
  assert.equal(result.videos[0].urls[0], 'https://example.com/video.mp4');
});
