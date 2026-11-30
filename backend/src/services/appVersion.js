const fs = require('fs');
const path = require('path');

/**
 * 최신 앱 버전 안내. 앱이 켜질 때 물어보고, 자기 버전(versionCode)이 더 낮으면 "새 업데이트" 팝업을 띄운다.
 *  - 내용은 backend/app-version.json 에 적는다. 새 APK를 배포할 때마다 build.gradle.kts 의 버전과 같게 고친다.
 *  - 파일이 바뀌면 서버를 다시 켜지 않아도 다음 요청부터 반영한다.
 *  - 파일이 없거나 잘못되면 versionCode 0 (업데이트 없음)으로 답한다.
 */

const FILE = process.env.APP_VERSION_FILE || path.join(__dirname, '..', '..', 'app-version.json');
const NONE = { versionCode: 0, versionName: '', notes: [], downloadUrl: '' };

let cached = { mtimeMs: -1, value: NONE };

function latest() {
  try {
    const { mtimeMs } = fs.statSync(FILE);
    if (mtimeMs === cached.mtimeMs) return cached.value;
    const raw = JSON.parse(fs.readFileSync(FILE, 'utf8').replace(/^﻿/, ''));
    const value = {
      versionCode: Number.isInteger(raw.versionCode) && raw.versionCode > 0 ? raw.versionCode : 0,
      versionName: typeof raw.versionName === 'string' ? raw.versionName : '',
      notes: Array.isArray(raw.notes) ? raw.notes.filter((n) => typeof n === 'string').slice(0, 10) : [],
      // 앱이 열 수 있는 https 주소만 내보낸다.
      downloadUrl: typeof raw.downloadUrl === 'string' && raw.downloadUrl.startsWith('https://') ? raw.downloadUrl : '',
    };
    cached = { mtimeMs, value };
    return value;
  } catch (e) {
    if (e.code !== 'ENOENT') console.error('app-version.json 을 읽지 못했어요:', e.message);
    return NONE;
  }
}

module.exports = { latest, FILE };
