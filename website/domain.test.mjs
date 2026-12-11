import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import test from 'node:test';

const [html, css, releaseBytes] = await Promise.all([
  readFile(new URL('./index.html', import.meta.url), 'utf8'),
  readFile(new URL('./styles.css', import.meta.url), 'utf8'),
  readFile(new URL('./release.json', import.meta.url)),
]);
const release = JSON.parse(releaseBytes);
// 站点部署到自己的域名后需要替换成实际地址；仓库里只保留中性占位。
const rootUrl = 'https://example.com/';
const apkHref = 'downloads/keywords-3.3.27-20261012-arm64-v8a-cloud-preview.apk';
const markup = html.replace(/<!--[\s\S]*?-->/g, '');

function attributes(opening) {
  return new Map([...opening.matchAll(/([\w:-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?/g)]
    .map(([, name, double, single, bare]) => [name.toLowerCase(), double ?? single ?? bare ?? '']));
}
function elements(tag, source = markup) {
  return [...source.matchAll(new RegExp('<' + tag + '\\b([^>]*)>', 'gi'))].map(([, opening]) => attributes(opening));
}

test('canonical and sharing metadata use the single official HTTPS root', () => {
  const head = markup.match(/<head\b[^>]*>([\s\S]*?)<\/head>/i)?.[1];
  assert.ok(head);
  const canonical = elements('link').filter(attrs => (attrs.get('rel') ?? '').split(/\s+/).includes('canonical'));
  assert.equal(canonical.length, 1, 'Do not duplicate the canonical link');
  assert.equal(canonical[0].get('href'), rootUrl);
  assert.ok(elements('link', head).some(attrs => attrs.get('rel') === 'canonical' && attrs.get('href') === rootUrl));
  const metadata = elements('meta');
  for (const [attribute, key, expected] of [
    ['property', 'og:url', rootUrl],
    ['property', 'og:image', rootUrl + 'assets/og.png?v=2'],
    ['name', 'twitter:image', rootUrl + 'assets/og.png?v=2'],
  ]) {
    const matches = metadata.filter(attrs => attrs.get(attribute) === key);
    assert.equal(matches.length, 1, 'Exactly one ' + key + ' value');
    assert.equal(matches[0].get('content'), expected);
    assert.ok(elements('meta', head).some(attrs => attrs.get(attribute) === key && attrs.get('content') === expected), key + ' belongs in the document head');
  }
});

test('the footer never carries a third party filing number or badge', () => {
  assert.doesNotMatch(markup, /ICP备|公网安备|beian\.(?:miit|mps)\.gov\.cn/, '备案信息属于原部署方，本仓库不得保留');
  assert.doesNotMatch(markup, /police-filing/, '备案图标样式随备案信息一并移除');
});

test('domain changes leave the 3.3.27 download and frozen release metadata untouched', () => {
  const downloads = elements('a').filter(attrs => /\.apk(?:[?#]|$)/.test(attrs.get('href') ?? ''));
  assert.equal(downloads.length, 2);
  for (const attrs of downloads) {
    assert.equal(attrs.get('href'), apkHref);
    assert.ok(attrs.has('download'));
  }
  assert.ok(elements('a').some(attrs => attrs.get('href') === apkHref + '.sha256'));
  assert.equal(release.version, '3.3.27');
  assert.equal(release.versionCode, 20261012);
  assert.equal('downloads/' + release.filename, apkHref);
  assert.equal(release.sha256, 'eb214dd56ff8ec3bae00bda1035d8c76a9e328d15b3c04ac8e97714987e12ea9');
  // 先归一化行尾再算哈希：仓库里的 blob 是 LF（CI 在 ubuntu 检出即 LF），
  // 而 Windows 工作区因 core.autocrlf=true 检出成 CRLF。守卫的意图是
  // 「release 元数据一个字节都没改」，不应随检出平台变化。
  const normalizedRelease = Buffer.from(releaseBytes.toString('utf8').replace(/\r\n/g, '\n'), 'utf8');
  assert.equal(createHash('sha256').update(normalizedRelease).digest('hex'), '5b788902aba1dd7518f28fec48315176009932b42327eb7f875fb4d9ab30d1a3',
    'The domain-only change must preserve every release metadata byte');
  assert.match(markup, /3\.3\.27 云内测 · 无需填写 API · 云翻译截止 2026-09-30/);
  assert.match(markup, /云内测截止 2026-09-30；到期停止内置云请求，本地输入和学习仍可使用。/);
});
