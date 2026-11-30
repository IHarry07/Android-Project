// 최신 앱 버전 안내 (업데이트 팝업)
const { describe, it, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const { api, startServer, stopServer } = require('./helpers');
const appVersion = require('../src/services/appVersion');

before(startServer);
after(stopServer);

describe('앱 버전 안내', () => {
  it('로그인 없이 최신 버전을 알려 준다 (app-version.json 과 build.gradle.kts 가 같다)', async () => {
    const r = await api('GET', '/api/app/version');
    assert.equal(r.status, 200);
    const { latest } = r.body;
    assert.ok(latest.versionCode > 0);
    assert.match(latest.versionName, /^\d+\.\d+\.\d+$/);
    assert.ok(Array.isArray(latest.notes) && latest.notes.length > 0);
    assert.match(latest.downloadUrl, /^https:\/\//);

    // 배포할 때 앱 버전과 안내 버전을 같이 올렸는지 확인한다.
    const gradle = fs.readFileSync(`${__dirname}/../../android-app/app/build.gradle.kts`, 'utf8');
    assert.equal(latest.versionCode, Number(/versionCode = (\d+)/.exec(gradle)[1]), 'versionCode 가 앱과 다름');
    assert.equal(latest.versionName, /versionName = "([^"]+)"/.exec(gradle)[1], 'versionName 이 앱과 다름');
    assert.equal(latest.versionName, require('../package.json').version, '서버 package.json 버전과 다름');
  });

  it('파일 내용이 이상하면 안전한 값만 내보낸다', () => {
    const saved = fs.readFileSync(appVersion.FILE);
    try {
      fs.writeFileSync(appVersion.FILE, JSON.stringify({ versionCode: 'x', downloadUrl: 'http://example.com', notes: [1, '좋아요'] }));
      const t = new Date(Date.now() + 5000);
      fs.utimesSync(appVersion.FILE, t, t);
      const v = appVersion.latest();
      assert.equal(v.versionCode, 0);
      assert.equal(v.downloadUrl, '');
      assert.deepEqual(v.notes, ['좋아요']);
    } finally {
      fs.writeFileSync(appVersion.FILE, saved);
    }
  });
});
