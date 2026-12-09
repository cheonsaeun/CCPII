'use strict';
// 네이버 클라우드 Maps(Directions 5, Geocoding) 호출.
// 로컬 서버는 환경변수의 키로 네이버 API를 호출한다.
const NAVER = 'https://maps.apigw.ntruss.com';

/** 경로 옵션: 화면 이름과 내비(NaviHelper RouteOption)로 옮길 때 가장 가까운 값 */
const OPTIONS = [
  { id: 'traoptimal', label: '추천 경로', navi: 'RECOMMENDED' },
  { id: 'traavoidcaronly', label: '자동차 전용도로 피하기', navi: 'FREE' },
  { id: 'traavoidtoll', label: '무료도로 우선', navi: 'FREE' },
];

/** 도시고속도로를 제외하는 기존 판정 기준을 이름과 지도 색상에 함께 적용한다. */
function sectionHighwayNames(section) {
  return (String(section.name || '').match(/[가-힣0-9]+고속도로/g) || [])
    .filter((name) => !name.includes('도시고속'));
}

function highwayNames(sections) {
  return [...new Set((sections || []).flatMap(sectionHighwayNames))];
}

/** 경로를 간소화하되 고속도로의 진입·진출 좌표는 보존한다. */
function routeGeometry(path = [], sections = []) {
  const last = path.length - 1;
  const count = Math.min(path.length, 150);
  const sampled = new Set(Array.from({ length: count }, (_, i) => Math.round(i * last / Math.max(1, count - 1))));
  const highwaySections = (sections || []).filter((s) =>
    Number.isInteger(s.pointIndex) && s.pointIndex >= 0 && s.pointIndex < last &&
    Number.isInteger(s.pointCount) && s.pointCount >= 2 && sectionHighwayNames(s).length > 0);
  const ranges = [];
  for (const section of highwaySections.sort((a, b) => a.pointIndex - b.pointIndex)) {
    const start = section.pointIndex;
    const end = Math.min(last, start + section.pointCount - 1);
    const previous = ranges.at(-1);
    if (previous && start <= previous[1]) previous[1] = Math.max(previous[1], end);
    else ranges.push([start, end]);
  }
  for (const [start, end] of ranges) {
    sampled.add(start);
    sampled.add(end);
  }
  const indices = [...sampled].sort((a, b) => a - b);
  const indexInPath = new Map(indices.map((original, i) => [original, i]));
  return {
    path: indices.map((i) => {
      const [lon, lat] = path[i];
      return [lat, lon];
    }),
    highwayRanges: ranges.map(([start, end]) => [indexInPath.get(start), indexInPath.get(end)]),
  };
}

const API_HUB = 'https://naverapihub.apigw.ntruss.com';

/** 검색 결과 제목의 <b> 같은 태그와 HTML 엔티티를 없앤다. */
function plain(s) {
  return String(s || '').replace(/<[^>]*>/g, '').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"').replace(/&#39;/g, "'").trim();
}

function createNaver({ clientId, clientSecret, searchId, searchSecret, proxyUrl, fetchImpl = fetch } = {}) {
  const enabled = !!(proxyUrl || (clientId && clientSecret));
  const searchEnabled = !!(proxyUrl || (searchId && searchSecret));
  const base = proxyUrl || NAVER;
  const headers = proxyUrl ? {} : { 'x-ncp-apigw-api-key-id': clientId, 'x-ncp-apigw-api-key': clientSecret };
  const searchBase = proxyUrl || API_HUB;
  const searchHeaders = proxyUrl ? {} : { 'x-ncp-apigw-api-key-id': searchId, 'x-ncp-apigw-api-key': searchSecret };
  const request = async (path, b = base, h = headers) => {
    const r = await fetchImpl(b + path, { headers: h, signal: AbortSignal.timeout(8000) });
    if (!r.ok) throw new Error(`naver ${r.status}`);
    return r;
  };
  const call = async (...args) => (await request(...args)).json();
  return {
    enabled,
    /** 장소 이름 검색(NAVER API HUB 검색-지역). 좌표는 WGS84 × 10^7 정수로 온다. */
    async places(query) {
      if (!searchEnabled) return [];
      const j = await call(`/search/v1/local?query=${encodeURIComponent(query)}&display=5&format=json`, searchBase, searchHeaders);
      return (j.items || []).slice(0, 5).map((i) => {
        const name = plain(i.title);
        const addr = i.roadAddress || i.address || '';
        return { address: addr ? `${name} · ${addr}` : name, name, lat: Number(i.mapy) / 1e7, lon: Number(i.mapx) / 1e7 };
      }).filter((p) => p.lat > 33 && p.lat < 39.5 && p.lon > 124 && p.lon < 132);
    },
    async geocode(query) {
      const j = await call(`/map-geocode/v2/geocode?query=${encodeURIComponent(query)}&count=5`);
      return (j.addresses || []).slice(0, 5).map((a) => ({
        address: a.roadAddress || a.jibunAddress,
        lat: Number(a.y),
        lon: Number(a.x),
      }));
    },
    async reverseGeocode({ lat, lon }) {
      const j = await call(`/map-reversegeocode/v2/gc?coords=${lon},${lat}&orders=roadaddr&output=json`);
      const road = j.results?.find((result) => result.name === 'roadaddr');
      const land = road?.land;
      if (!land?.name || !land.number1) return null;
      const { area1, area2, area3 } = road.region || {};
      const township = /[읍면]$/.test(area3?.name || '') ? area3.name : '';
      return [area1?.name, area2?.name, township, land.name, land.number1].filter(Boolean).join(' ');
    },
    async staticMap({ lat, lon }, zoom, width) {
      const r = await request(`/map-static/v2/raster?w=${width}&h=${width / 3}&scale=2&format=png&center=${lon},${lat}&level=${zoom}`);
      if (!r.headers.get('content-type')?.startsWith('image/png') || !r.body) throw new Error('naver static map format');
      const chunks = [];
      let size = 0;
      for await (const chunk of r.body) {
        size += chunk.byteLength;
        if (size > 768 * 1024) throw new Error('naver static map size');
        chunks.push(chunk);
      }
      if (size === 0) throw new Error('naver static map empty');
      return Buffer.concat(chunks, size).toString('base64');
    },
    async routes(start, goal) {
      const opt = OPTIONS.map((o) => o.id).join(':');
      const j = await call(`/map-direction/v1/driving?start=${start.lon},${start.lat}&goal=${goal.lon},${goal.lat}&option=${opt}`);
      if (j.code !== 0) return [];
      return OPTIONS.filter((o) => j.route && j.route[o.id]).map((o) => {
        const r = j.route[o.id][0];
        return {
          option: o.id,
          label: o.label,
          naviOption: o.navi,
          distanceM: r.summary.distance,
          durationS: Math.round(r.summary.duration / 1000),
          tollFare: r.summary.tollFare || 0,
          highways: highwayNames(r.section),
          ...routeGeometry(r.path, r.section),
        };
      });
    },
  };
}

module.exports = { createNaver, OPTIONS, highwayNames, routeGeometry, plain };
