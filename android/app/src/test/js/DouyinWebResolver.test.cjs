const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { test } = require('node:test');

// Run the actual browser extraction script with deterministic page/player fixtures.
const source = fs.readFileSync(path.join(__dirname, '../../main/java/com/su/downloader/engine/DouyinWebResolver.kt'), 'utf8');
const script = source.split('internal fun playerDataScript(expectedId: String): String = """')[1]
  .split('""".trimIndent()')[0];
const diagScript = source.split('internal fun pageDiagnosticScript(expectedId: String): String = """')[1]
  .split('""".trimIndent()')[0];
const id = '7123456789012345678';
const image = { displayImage: { urlList: ['https://example.com/1.jpg'] } };
const video = { bitRateList: [{ playAddr: { urlList: ['https://example.com/video.mp4'] }, width: 1080, height: 1920 }] };

function extract({ info, router, render, pathname = `/video/${id}`, hostname = 'www.douyin.com', expectedId = id, dom = [], frames = [], performance } = {}) {
  const result = vm.runInNewContext(script.replace('${JSONObject.quote(expectedId)}', JSON.stringify(expectedId)), {
    window: { player: { config: { awemeInfo: info } }, _ROUTER_DATA: router, performance },
    URL,
    location: { href: `https://${hostname}${pathname}`, pathname: pathname.split('?')[0], hostname },
    document: {
      title: 'Fixture',
      getElementById: () => render ? { textContent: encodeURIComponent(JSON.stringify(render)) } : null,
      querySelector: selector => selector === 'video' ? dom[0] : null,
      querySelectorAll: selector => selector.startsWith('iframe') ? frames : dom,
    },
    getComputedStyle: frame => frame.style,
  });
  if (['gallery-pending', 'verification-required', 'target-pending', 'off-target'].includes(result)) return result;
  return result ? JSON.parse(result) : null;
}

function diagnose({
  info, router, render, pathname = `/video/${id}`, hostname = 'www.douyin.com',
  expectedId = id, readyState = 'complete', dom = [], frames = [], captchaEl = null,
  performance, innerWidth = 1280, innerHeight = 720,
} = {}) {
  const result = vm.runInNewContext(diagScript.replace('${JSONObject.quote(expectedId)}', JSON.stringify(expectedId)), {
    window: { player: { config: { awemeInfo: info } }, _ROUTER_DATA: router, performance, innerWidth, innerHeight },
    URL,
    location: { href: `https://${hostname}${pathname}`, pathname: pathname.split('?')[0], hostname },
    document: {
      readyState,
      getElementById: () => render ? { textContent: encodeURIComponent(JSON.stringify(render)) } : null,
      querySelector: selector => selector.includes('captcha') ? captchaEl : null,
      querySelectorAll: selector => selector.startsWith('iframe') ? frames : dom,
    },
  });
  return JSON.parse(result);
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
  assert.equal(extract({ pathname: `/note/${id}`, info: { awemeId: id, video }, dom: [{ currentSrc: 'https://example.com/live.mp4' }] }), 'gallery-pending');
});

test('recommended player cannot supply DOM video for a different work', () => {
  assert.equal(extract({ info: { awemeId: '7999999999999999999', video }, dom: [{ currentSrc: 'https://example.com/other.mp4' }] }), null);
});

test('ordinary video continues to expose portrait formats', () => {
  const result = extract({ info: { awemeId: id, video } });
  assert.equal(result.id, id);
  assert.equal(result.videos[0].height, 1920);
});

test('only navigation and matching detail timings are returned, without the request URL', () => {
  const detail = 'https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=';
  const performance = {
    now: () => 830.2,
    getEntriesByType: type => type === 'navigation'
      ? [{ responseStart: 170.6, domContentLoadedEventEnd: 340.3 }]
      : [
          { name: detail + '999', startTime: 1, responseEnd: 2 },
          { name: detail.replace('www.douyin.com', 'notdouyin.com') + id, startTime: 3, responseEnd: 4 },
          { name: detail + id + '&token=secret', startTime: 411.2, responseEnd: 679.7 },
        ],
  };
  const result = extract({ info: { awemeId: id, video }, performance });
  assert.deepEqual(result.timing, { source: 'player', response: 171, dom: 340, sample: 830, detailStart: 411, detailEnd: 680 });
  assert.equal(result.videos[0].height, 1920);
});

test('missing browser timing support cannot block gallery or video extraction', () => {
  const performance = { getEntriesByType() { throw Error('unavailable'); } };
  const gallery = extract({ render: { aweme_id: id, images: [image] }, performance });
  assert.deepEqual(gallery.timing, { source: 'render' });
  assert.equal(gallery.detail.images.length, 1);
  const result = extract({ info: { awemeId: id }, router: { detail: { aweme_id: id, video } } });
  assert.deepEqual(result.timing, { source: 'router' });
  assert.equal(result.id, id);
  assert.equal(extract({ info: { awemeId: id, video: {} } }), 'target-pending');
});

test('empty photo metadata does not block an ordinary video', () => {
  const result = extract({ info: { awemeId: id, video, images: [], imagePostInfo: { images: [] } } });
  assert.equal(result.videos[0].height, 1920);
});

test('unidentified DOM videos are rejected even on the target page', () => {
  assert.equal(extract({ dom: [{ currentSrc: 'https://example.com/other.mp4' }] }), null);
});

test('target router video wins over a recommended player and DOM video', () => {
  const result = extract({
    info: { awemeId: '7999999999999999999', video },
    router: { loaderData: { videoInfoRes: { item_list: [{ aweme_id: id, desc: 'Target', video }] } } },
    dom: [{ currentSrc: 'https://example.com/other.mp4' }],
  });
  assert.equal(result.id, id);
  assert.equal(result.title, 'Target');
  assert.equal(result.videos[0].urls[0], 'https://example.com/video.mp4');
});

test('snake-case hydrated video retains formats and author metadata', () => {
  const result = extract({ router: { detail: { aweme_id: id, author: { nickname: 'Author' }, video: {
    duration: 12000, cover: { url_list: ['https://example.com/cover.jpg'] },
    bit_rate: [{ play_addr: { url_list: ['https://example.com/target.mp4'] }, width: 1080, height: 1920, is_h265: 1 }],
  } } } });
  assert.equal(result.id, id);
  assert.equal(result.author, 'Author');
  assert.equal(result.durationMs, 12000);
  assert.equal(result.thumbnail, 'https://example.com/cover.jpg');
  assert.equal(result.videos[0].height, 1920);
  assert.equal(result.videos[0].isH265, true);
});

test('encoded RENDER_DATA can provide an ordinary target video', () => {
  assert.equal(extract({ render: { detail: { aweme_id: id, video } } }).id, id);
});

test('single play address is accepted only inside the identified target work', () => {
  const single = { play_addr: { url_list: ['https://example.com/single.mp4'] }, width: 720, height: 1280 };
  assert.equal(extract({ router: { detail: { aweme_id: id, video: single } } }).videos[0].urls[0], 'https://example.com/single.mp4');
  assert.equal(extract({ info: { video: single } }), null);
});

test('missing or unrelated player cannot make a recommendation page a target', () => {
  assert.equal(extract({ pathname: '/', expectedId: '', info: { awemeId: id, video } }), null);
  assert.equal(extract({ router: { detail: { aweme_id: '7999999999999999999', video } } }), null);
});

test('page navigation to another work cannot change the locked target', () => {
  assert.equal(extract({ pathname: '/video/7999999999999999999', info: { awemeId: '7999999999999999999', video } }), 'off-target');
  assert.equal(extract({ pathname: '/jingxuan?modal_id=7999999999999999999', info: { awemeId: '7999999999999999999', video } }), 'off-target');
});

test('locked identity remains usable when the page URL no longer contains an id', () => {
  assert.equal(extract({ pathname: '/', router: { detail: { aweme_id: id, video } } }).id, id);
});

test('partial target player cannot hide complete target detail', () => {
  assert.equal(extract({ info: { awemeId: id, video: {} }, router: { detail: { aweme_id: id, video } } }).videos[0].height, 1920);
});

test('unsafe numeric work ids and id-less metadata never pass the identity check', () => {
  assert.equal(extract({ info: { awemeId: Number(id), video } }), null);
  assert.equal(extract({ info: { video }, dom: [{ currentSrc: 'https://example.com/other.mp4' }] }), null);
});

test('separate audio formats are retained for the matching work', () => {
  const result = extract({ info: { awemeId: id, video: { ...video, bitRateAudioList: [
    { playAddr: { urlList: ['https://example.com/audio.m4a'] }, bitRate: 128000 },
  ] } } });
  assert.equal(result.audios[0].urls[0], 'https://example.com/audio.m4a');
});

test('known gallery without image resources cannot use its slideshow video', () => {
  assert.equal(extract({ info: { awemeId: id, awemeType: 68, video } }), 'gallery-pending');
});

test('verification is reported only for a visible challenge without a player', () => {
  const frame = { offsetWidth: 320, offsetHeight: 240, style: { visibility: 'visible', opacity: '1' } };
  assert.equal(extract({ frames: [frame] }), 'verification-required');
  assert.equal(extract({ frames: [{ ...frame, offsetWidth: 0 }] }), null);
  assert.equal(extract({ frames: [{ ...frame, style: { visibility: 'hidden', opacity: '1' } }] }), null);
  assert.equal(extract({ frames: [frame], dom: [{}] }), null);
  assert.equal(extract({ frames: [frame], info: { awemeId: id, video } }).id, id);
  assert.equal(extract({ frames: [frame], info: { awemeId: id, images: [image] } }).mediaKind, 'gallery');
});


test('per-tier snake-case address cannot be replaced by the default camel-case address', () => {
  const result = extract({ router: { detail: { aweme_id: id, video: {
    playAddr: { urlList: ['https://example.com/default-720.mp4'] },
    bit_rate: [{ play_addr: { url_list: ['https://example.com/tier-1080.mp4'], width: 1080, height: 1920 } }],
  } } } });
  assert.equal(result.videos[0].urls[0], 'https://example.com/tier-1080.mp4');
  assert.equal(result.videos[0].height, 1920);
});

test('verification route is reported even without an iframe when no player exists', () => {
  assert.equal(extract({ pathname: '/verifycenter' }), 'verification-required');
  assert.equal(extract({ hostname: 'verify.snssdk.com', pathname: '/challenge' }), 'verification-required');
  assert.equal(extract({ pathname: '/verifycenter', dom: [{}] }), null);
});

test('pageDiagnosticScript classifies home feed playing another video with viewport', () => {
  const result = diagnose({
    pathname: '/jingxuan',
    info: { awemeId: '7999999999999999999' },
    router: { unrelated: true },
    dom: [{ currentSrc: 'https://example.com/other.mp4' }],
    innerWidth: 1280,
    innerHeight: 720,
  });
  assert.deepEqual(result, {
    page: 'home', ready: 'complete', player: 'other', router: 1, render: 0,
    videos: 1, videoSrc: 1, verify: 'none', detail: 'none', detailCount: 0, vw: 1280, vh: 720,
  });
});

test('pageDiagnosticScript reports DOM captcha and detail resource status without leaking URLs', () => {
  const detail = 'https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=' + id + '&token=secret';
  const result = diagnose({
    info: { awemeId: id },
    render: { detail: { aweme_id: id } },
    captchaEl: {},
    performance: {
      getEntriesByType: () => [
        { name: detail, responseEnd: 0 },
        { name: detail, responseEnd: 350 },
        { name: 'https://notdouyin.com/aweme/detail/', responseEnd: 100 },
      ],
    },
  });
  assert.deepEqual(result, {
    page: 'video_match', ready: 'complete', player: 'match', router: 0, render: 2,
    videos: 0, videoSrc: 0, verify: 'dom', detail: 'done', detailCount: 2, vw: 1280, vh: 720,
  });
  assert.equal(JSON.stringify(result).includes('secret'), false);
  assert.equal(JSON.stringify(result).includes(id), false);
});
