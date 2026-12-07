<template>
  <a-modal v-model:open="visible" title="地图选点" :width="860" ok-text="确定" cancel-text="取消" @ok="confirm">
    <div class="map-picker">
      <a-input-search
        v-model:value="keyword"
        placeholder="搜索地址，如：广州塔、越秀公园"
        enter-button="搜索"
        :loading="searching"
        style="margin-bottom: 8px"
        @search="doSearch"
      />
      <div v-if="results.length" class="search-results">
        <div v-for="(r, i) in results" :key="i" class="result-item" @click="applyResult(r)">
          <span class="result-name">{{ r.label }}</span>
          <span class="result-coord">{{ r.lat.toFixed(5) }}, {{ r.lng.toFixed(5) }}</span>
        </div>
      </div>
      <div ref="mapEl" class="map-container"></div>
      <div class="picker-tip">
        点击地图取点，可拖动标记微调；当前：{{ picked ? `${picked.lat.toFixed(6)}, ${picked.lng.toFixed(6)}` : '未选点' }}
        <span v-if="picked?.address">（{{ picked.address }}）</span>
      </div>
    </div>
  </a-modal>
</template>

<script lang="ts" name="operations-map-picker-modal" setup>
  import { nextTick, ref, watch } from 'vue';
  import L from 'leaflet';
  import 'leaflet/dist/leaflet.css';
  import { useMessage } from '/@/hooks/web/useMessage';

  const { createMessage } = useMessage();

  interface PickedPoint {
    lat: number;
    lng: number;
    address: string;
  }

  interface SearchResult {
    label: string;
    lat: number;
    lng: number;
    address?: string;
  }

  const emit = defineEmits<{ (e: 'picked', value: { latitude: number; longitude: number; address: string }): void }>();

  const visible = ref(false);
  const keyword = ref('');
  const searching = ref(false);
  const results = ref<SearchResult[]>([]);
  const picked = ref<PickedPoint | null>(null);
  const mapEl = ref<HTMLDivElement>();

  let map: L.Map | null = null;
  let marker: L.Marker | null = null;
  /** 初始点（打开弹窗时带入已有坐标） */
  let initialPoint: { lat: number; lng: number } | null = null;

  // 高德底图为 GCJ-02 坐标系，Leaflet 点选/展示为 WGS-84，需互转（国测局近似算法，误差 1~2m）
  const PI = Math.PI;
  const A = 6378245.0;
  const EE = 0.00669342162296594323;

  function outOfChina(lat: number, lng: number): boolean {
    return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271;
  }

  function transformLat(x: number, y: number): number {
    let ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
    ret += ((20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0) / 3.0;
    ret += ((y * PI + (20.0 * Math.sin((y * PI) / 3.0)) * 2.0) / 3.0) * 0.2;
    ret += (((y * PI) / 3.0 + (y * Math.sin((x * PI) / 3.0)) * 20.0) / 3.0) * 0.2;
    return ret;
  }

  function transformLng(x: number, y: number): number {
    let ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
    ret += ((20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0) / 3.0;
    ret += ((2.0 * Math.sin(x * PI) + 40.0 * Math.sin((x / 3.0) * PI)) * 2.0) / 3.0;
    ret += ((x * PI + (40.0 * Math.sin((x / 3.0) * PI)) * 2.0) / 3.0) * 0.1;
    return ret;
  }

  /** WGS-84 → GCJ-02（仅用于在 GCJ-02 底图上正确展示真实坐标点） */
  function wgs2gcj(wgsLat: number, wgsLng: number): [number, number] {
    if (outOfChina(wgsLat, wgsLng)) return [wgsLat, wgsLng];
    let dLat = transformLat(wgsLng - 105.0, wgsLat - 35.0);
    let dLng = transformLng(wgsLng - 105.0, wgsLat - 35.0);
    const radLat = (wgsLat / 180.0) * PI;
    let magic = Math.sin(radLat);
    magic = 1 - EE * magic * magic;
    const sqrtMagic = Math.sqrt(magic);
    dLat = (dLat * 180.0) / (((A * (1 - EE)) / (magic * sqrtMagic)) * PI);
    dLng = (dLng * 180.0) / ((A / sqrtMagic) * Math.cos(radLat) * PI);
    return [wgsLat + dLat, wgsLng + dLng];
  }

  /** GCJ-02 → WGS-84（底图点选坐标还原为真实经纬度，供存储与 App 距离计算） */
  function gcj2wgs(gcjLat: number, gcjLng: number): [number, number] {
    const [gLat, gLng] = wgs2gcj(gcjLat, gcjLng);
    return [gcjLat - (gLat - gcjLat), gcjLng - (gLng - gcjLng)];
  }

  const PIN_HTML = '<div class="pick-pin"><div class="pick-pin-dot"></div></div>';

  function ensureMap() {
    if (map || !mapEl.value) return;
    const [cLat, cLng] = wgs2gcj(23.106644, 113.324435);
    map = L.map(mapEl.value, { center: [cLat, cLng], zoom: 12, zoomControl: true });
    // 高德矢量底图（免 key 瓦片，中文渲染好；坐标系 GCJ-02）
    L.tileLayer('https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x={x}&y={y}&z={z}', {
      subdomains: ['1', '2', '3', '4'],
      maxZoom: 18,
      attribution: '高德地图',
    }).addTo(map);
    map.on('click', (e: L.LeafletMouseEvent) => {
      setPicked(e.latlng.lat, e.latlng.lng, '', true);
    });
  }

  function refreshMapSize() {
    nextTick(() => {
      setTimeout(() => map?.invalidateSize(), 200);
    });
  }

  function setMarker(wgsLat: number, wgsLng: number) {
    if (!map) return;
    const [gcjLat, gcjLng] = wgs2gcj(wgsLat, wgsLng);
    const icon = L.divIcon({ className: 'pick-pin-wrap', html: PIN_HTML, iconSize: [18, 18], iconAnchor: [9, 9] });
    if (marker) {
      marker.setLatLng([gcjLat, gcjLng]);
    } else {
      marker = L.marker([gcjLat, gcjLng], { icon, draggable: true }).addTo(map);
      marker.on('dragend', () => {
        const p = marker!.getLatLng();
        setPicked(p.lat, p.lng, '', true);
      });
    }
  }

  /** 记录选点（入参为 WGS-84 真实坐标）；reverse=true 时尝试反查地址 */
  function setPicked(wgsLat: number, wgsLng: number, address: string, reverse: boolean) {
    picked.value = { lat: wgsLat, lng: wgsLng, address: address || '' };
    setMarker(wgsLat, wgsLng);
    if (reverse) {
      reverseGeocode(wgsLat, wgsLng).then((addr) => {
        if (addr && picked.value && picked.value.lat === wgsLat && picked.value.lng === wgsLng) {
          picked.value.address = addr;
        }
      });
    }
  }

  async function reverseGeocode(lat: number, lng: number): Promise<string> {
    try {
      const res = await fetchJson(`https://photon.komoot.io/reverse?lat=${lat}&lon=${lng}`);
      const f = res?.features?.[0]?.properties;
      if (f) {
        return [f.state, f.city, f.name || f.street].filter(Boolean).join('');
      }
    } catch (_) {
      // 反查失败不影响选点
    }
    try {
      const res = await fetchJson(
        `https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${lat}&lon=${lng}&accept-language=zh-CN`,
      );
      return res?.display_name || '';
    } catch (_) {
      return '';
    }
  }

  async function fetchJson(url: string, timeoutMs = 8000): Promise<any> {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const res = await fetch(url, { signal: controller.signal });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return await res.json();
    } finally {
      clearTimeout(timer);
    }
  }

  async function doSearch() {
    const q = keyword.value.trim();
    if (!q) return;
    searching.value = true;
    results.value = [];
    try {
      let list = await searchPhoton(q);
      if (!list.length) {
        list = await searchNominatim(q);
      }
      results.value = list;
      if (!list.length) {
        createMessage.warning('未找到该地址，可直接在地图上点选位置');
      }
    } catch (_) {
      createMessage.error('地址搜索服务不可用，可直接在地图上点选位置');
    } finally {
      searching.value = false;
    }
  }

  async function searchPhoton(q: string): Promise<SearchResult[]> {
    const res = await fetchJson(`https://photon.komoot.io/api/?q=${encodeURIComponent(q)}&limit=8`);
    return (res?.features ?? [])
      .map((f: any) => {
        const p = f?.properties ?? {};
        const coords = f?.geometry?.coordinates ?? [];
        const lng = Number(coords[0]);
        const lat = Number(coords[1]);
        if (!isFinite(lat) || !isFinite(lng)) return null;
        const label = [p.state, p.city, p.name || p.street].filter(Boolean).join('');
        return { label: label || `${lat.toFixed(5)}, ${lng.toFixed(5)}`, lat, lng, address: label } as SearchResult;
      })
      .filter(Boolean) as SearchResult[];
  }

  async function searchNominatim(q: string): Promise<SearchResult[]> {
    const res = await fetchJson(
      `https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&accept-language=zh-CN&q=${encodeURIComponent(q)}`,
    );
    return (res ?? [])
      .map((it: any) => {
        const lat = Number(it?.lat);
        const lng = Number(it?.lon);
        if (!isFinite(lat) || !isFinite(lng)) return null;
        return { label: it?.display_name || `${lat.toFixed(5)}, ${lng.toFixed(5)}`, lat, lng, address: it?.display_name || '' } as SearchResult;
      })
      .filter(Boolean) as SearchResult[];
  }

  function applyResult(r: SearchResult) {
    setPicked(r.lat, r.lng, r.address || r.label, false);
    const [gLat, gLng] = wgs2gcj(r.lat, r.lng);
    map?.flyTo([gLat, gLng], 16);
  }

  function confirm() {
    if (!picked.value) {
      createMessage.warning('请先在地图上点选或搜索选取位置');
      return;
    }
    emit('picked', { latitude: picked.value.lat, longitude: picked.value.lng, address: picked.value.address || '' });
    visible.value = false;
  }

  /** 打开弹窗；initial 为已有坐标（WGS-84，编辑时带入） */
  function open(initial?: { latitude?: number; longitude?: number }) {
    results.value = [];
    keyword.value = '';
    picked.value = null;
    initialPoint = null;
    visible.value = true;
    if (initial && initial.latitude != null && initial.longitude != null) {
      initialPoint = { lat: Number(initial.latitude), lng: Number(initial.longitude) };
    }
    nextTick(() => {
      refreshMapSize();
      ensureMap();
      refreshMapSize();
      if (initialPoint) {
        setPicked(initialPoint.lat, initialPoint.lng, '', false);
        const [gLat, gLng] = wgs2gcj(initialPoint.lat, initialPoint.lng);
        map?.setView([gLat, gLng], 16);
      } else {
        const [dLat, dLng] = wgs2gcj(23.106644, 113.324435);
        map?.setView([dLat, dLng], 12);
        marker?.remove();
        marker = null;
      }
    });
  }

  defineExpose({ open });

  watch(visible, (v) => {
    if (v) {
      refreshMapSize();
    }
  });
</script>

<style lang="less" scoped>
  .map-picker {
    .search-results {
      max-height: 150px;
      overflow-y: auto;
      border: 1px solid #eee;
      border-radius: 6px;
      margin-bottom: 8px;

      .result-item {
        display: flex;
        justify-content: space-between;
        gap: 12px;
        padding: 6px 10px;
        cursor: pointer;
        font-size: 13px;

        &:hover {
          background: #f5f5f5;
        }

        .result-coord {
          color: #999;
          flex-shrink: 0;
        }
      }
    }

    .map-container {
      height: 420px;
      border-radius: 6px;
      border: 1px solid #e5e5e5;
    }

    .picker-tip {
      margin-top: 8px;
      font-size: 12px;
      color: #999;
    }
  }
</style>

<style lang="less">
  // Leaflet divIcon 渲染在 modal teleport 下，不能加 scoped
  .pick-pin {
    .pick-pin-dot {
      width: 14px;
      height: 14px;
      margin: 2px;
      border-radius: 50%;
      background: #1677ff;
      border: 2px solid #fff;
      box-shadow: 0 1px 4px rgba(0, 0, 0, 0.4);
    }
  }
</style>
