/*
 * 在线机票预订系统 - 方案一（瘦客户端）
 * 浏览器端只负责收集输入、展示协调服务器返回的结果；所有业务规则（航班组合、中转时间校验、
 * 余票过滤、同航司折扣、座位分配、预订/取消编排）都在协调服务器与航空公司服务器中完成。
 */
(function () {
  'use strict';

  const { createApp, ref, reactive, computed, onMounted, onBeforeUnmount, nextTick, watch } = Vue;

  const RESULT_PAGE_SIZE = 8;
  const SEAT_ORDER = ['WINDOW', 'AISLE', 'MIDDLE'];
  const SEAT_META = {
    WINDOW: { label: '靠窗', desc: 'A / F 列 · 看云与日落', highlight: [1, 6] },
    AISLE: { label: '靠过道', desc: 'C / D 列 · 出入更方便', highlight: [3, 4] },
    MIDDLE: { label: '中间', desc: 'B / E 列 · 位于两人之间', highlight: [2, 5] }
  };

  /** Calls the coordinator's JSON API and normalises error responses. */
  async function api(path, options) {
    const opts = Object.assign({ method: 'GET' }, options || {});
    const headers = { Accept: 'application/json' };
    if (opts.body) {
      headers['Content-Type'] = 'application/json; charset=utf-8';
    }
    opts.headers = headers;
    let response;
    try {
      response = await fetch(path, opts);
    } catch (networkError) {
      const err = new Error('无法连接协调服务器，请确认服务正在运行后重试');
      err.code = 'NETWORK_ERROR';
      throw err;
    }
    let data = null;
    const text = await response.text();
    if (text) {
      try {
        data = JSON.parse(text);
      } catch (parseError) {
        data = null;
      }
    }
    if (!response.ok) {
      const info = data && data.error ? data.error : {};
      const err = new Error(info.message || ('请求失败（HTTP ' + response.status + '）'));
      err.code = info.code || 'HTTP_' + response.status;
      err.status = response.status;
      err.details = info.details || null;
      throw err;
    }
    return data;
  }

  // ----------------------------------------------------------- format helpers

  function formatMoney(value) {
    const n = Number(value);
    if (!Number.isFinite(n)) return '¥—';
    return '¥' + n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  }

  function trimZero(value) {
    const n = Number(value);
    return Number.isFinite(n) ? String(n) : '';
  }

  /** Extracts HH:mm from a LocalDateTime string such as 2026-12-21T12:00. */
  function hm(value) {
    if (!value) return '--:--';
    const s = String(value);
    const idx = s.indexOf('T');
    const timePart = idx >= 0 ? s.slice(idx + 1) : s;
    return timePart.slice(0, 5);
  }

  function formatDuration(minutes) {
    const total = Math.max(0, Math.round(Number(minutes) || 0));
    const h = Math.floor(total / 60);
    const m = total % 60;
    if (h === 0) return m + '分钟';
    if (m === 0) return h + '小时';
    return h + '小时' + String(m).padStart(2, '0') + '分';
  }

  function formatDateCN(dateStr) {
    if (!dateStr) return '';
    const parts = String(dateStr).slice(0, 10).split('-').map(Number);
    if (parts.length !== 3 || parts.some(Number.isNaN)) return String(dateStr);
    const dt = new Date(parts[0], parts[1] - 1, parts[2]);
    const week = '日一二三四五六'[dt.getDay()];
    return parts[1] + '月' + parts[2] + '日 周' + week;
  }

  function formatDateLong(dateStr) {
    if (!dateStr) return '';
    const parts = String(dateStr).slice(0, 10).split('-').map(Number);
    if (parts.length !== 3 || parts.some(Number.isNaN)) return String(dateStr);
    const dt = new Date(parts[0], parts[1] - 1, parts[2]);
    const week = '日一二三四五六'[dt.getDay()];
    return parts[0] + '年' + parts[1] + '月' + parts[2] + '日 周' + week;
  }

  function pad2(n) {
    return String(n).padStart(2, '0');
  }

  function formatDateTime(instant) {
    if (!instant) return '—';
    const dt = new Date(instant);
    if (Number.isNaN(dt.getTime())) return String(instant);
    const pad = function (n) { return String(n).padStart(2, '0'); };
    return dt.getFullYear() + '-' + pad(dt.getMonth() + 1) + '-' + pad(dt.getDate())
      + ' ' + pad(dt.getHours()) + ':' + pad(dt.getMinutes());
  }

  function addDaysIso(dateStr, days) {
    const dt = new Date(dateStr + 'T00:00:00Z');
    dt.setUTCDate(dt.getUTCDate() + days);
    return dt.toISOString().slice(0, 10);
  }

  function seatLabel(code) {
    if (SEAT_META[code]) return SEAT_META[code].label;
    return code || '';
  }

  function airlineClass(code) {
    return 'air-' + String(code || '').toLowerCase();
  }

  function maskPassport(passport) {
    const s = String(passport || '');
    if (s.length <= 4) return s;
    return s.slice(0, 2) + '****' + s.slice(-2);
  }

  function validName(value) {
    const name = String(value || '').trim().replace(/\s+/g, ' ');
    const length = Array.from(name).length;
    if (length < 2 || length > 64) return false;
    return /^[\p{L} .·'\-]+$/u.test(name);
  }

  function validPassport(value) {
    return /^[A-Z0-9]{5,20}$/i.test(String(value || '').trim());
  }

  // ------------------------------------------------------------------- app

  createApp({
    setup() {
      // ----- catalogue & health -----
      const meta = ref(null);
      const metaError = ref('');
      const health = ref(null);
      const resultsEl = ref(null);
      const modalEl = ref(null);

      // ----- search -----
      const form = reactive({ from: '', to: '', date: '', passengers: 1, airlines: [], sort: 'price' });
      const formError = ref('');
      const searching = ref(false);
      const searchError = ref('');
      const results = ref(null);
      const lastQuery = ref(null);
      const visibleCount = ref(RESULT_PAGE_SIZE);

      // ----- booking flow -----
      const bookingOpen = ref(false);
      const bookingView = ref('book');
      const bookingTrip = ref(null);
      const bookingQuery = ref(null);
      const bookingPassengers = ref([]);
      const seatPref = ref('');
      const bookingAttempted = ref(false);
      const bookingError = ref('');
      const bookingSubmitting = ref(false);

      // ----- receipt / cancellation / lookup -----
      const receipt = ref(null);
      const receiptContext = ref('book');
      const receiptPassport = ref('');
      const cancelConfirm = ref(false);
      const cancelling = ref(false);
      const receiptActionError = ref('');
      const copied = ref(false);
      const lookupRef = ref('');
      const lookupPassport = ref('');
      const lookupError = ref('');
      const lookupLoading = ref(false);

      // ----- toast -----
      const toast = ref(null);
      let toastTimer = null;
      function showToast(message, type) {
        toast.value = { message: message, type: type || 'info', id: Date.now() };
        clearTimeout(toastTimer);
        toastTimer = setTimeout(function () { toast.value = null; }, 3200);
      }

      // ------------------------------------------------------------ computed

      const healthText = computed(function () {
        if (health.value && Array.isArray(health.value.airlines)) {
          const up = health.value.airlines.filter(function (a) { return a.status === 'UP'; }).length;
          return up + '/' + health.value.airlines.length + ' 家航空公司在线';
        }
        if (meta.value) {
          const up = meta.value.airlines.filter(function (a) { return a.online; }).length;
          return up + '/' + meta.value.airlines.length + ' 家航空公司在线';
        }
        return '服务连接中';
      });

      const healthClass = computed(function () {
        if (health.value && Array.isArray(health.value.airlines) && health.value.airlines.length) {
          const up = health.value.airlines.filter(function (a) { return a.status === 'UP'; }).length;
          if (up === health.value.airlines.length) return 'ok';
          return up > 0 ? 'warn' : 'down';
        }
        if (meta.value) {
          const up = meta.value.airlines.filter(function (a) { return a.online; }).length;
          if (up === meta.value.airlines.length) return 'ok';
          return up > 0 ? 'warn' : 'down';
        }
        return 'warn';
      });

      const healthTitle = computed(function () {
        if (health.value && Array.isArray(health.value.airlines)) {
          return health.value.airlines.map(function (a) {
            if (a.status === 'UP') return a.code + ': 在线 (' + a.latencyMs + 'ms)';
            return a.code + ': 离线';
          }).join(' · ');
        }
        return '航空公司服务器状态';
      });

      const allAirlinesSelected = computed(function () {
        if (!meta.value) return false;
        const online = meta.value.airlines.filter(function (a) { return a.online; }).map(function (a) { return a.code; });
        return online.length > 0 && online.every(function (code) { return form.airlines.includes(code); });
      });

      const visibleWarnings = computed(function () {
        const list = [];
        const seen = new Set();
        function addAll(warnings) {
          (warnings || []).forEach(function (w) {
            const key = (w.airlineCode || '') + '|' + (w.message || '');
            if (!seen.has(key)) {
              seen.add(key);
              list.push(w);
            }
          });
        }
        if (meta.value) addAll(meta.value.warnings);
        if (results.value) addAll(results.value.warnings);
        return list;
      });

      const visibleTrips = computed(function () {
        return results.value ? results.value.trips.slice(0, visibleCount.value) : [];
      });

      const hasMoreTrips = computed(function () {
        return results.value ? results.value.trips.length > visibleCount.value : false;
      });

      const resultsCountText = computed(function () {
        if (!results.value) return '';
        const total = results.value.totalFound || 0;
        const shown = visibleTrips.value.length;
        return total > shown ? '共找到 ' + total + ' 个 · 展示前 ' + shown + ' 个' : '共找到 ' + total + ' 个行程';
      });

      const seatOptions = computed(function () {
        const trip = bookingTrip.value;
        if (!trip) return [];
        return SEAT_ORDER.map(function (code) {
          const key = code.toLowerCase();
          const meta = SEAT_META[code];
          const perLeg = trip.legs.map(function (leg) {
            return { flightNumber: leg.flightNumber, count: Number(leg.seats ? leg.seats[key] : 0) || 0 };
          });
          const available = Math.min.apply(null, perLeg.map(function (x) { return x.count; }));
          return {
            code: code,
            label: meta.label,
            desc: meta.desc,
            highlight: meta.highlight,
            available: available,
            enabled: available >= trip.passengerCount,
            perLegText: perLeg.map(function (x) { return x.flightNumber + ' ' + x.count + ' 个'; }).join(' / ')
          };
        });
      });

      const noSeatPreferenceAvailable = computed(function () {
        return seatOptions.value.length > 0 && seatOptions.value.every(function (o) { return !o.enabled; });
      });

      const modalTitle = computed(function () {
        if (receipt.value) return '电子回执';
        return bookingView.value === 'lookup' ? '管理预订' : '确认行程与乘客信息';
      });

      const receiptTitle = computed(function () {
        const r = receipt.value;
        if (!r) return '';
        if (r.status === 'CONFIRMED') return '预订成功，行程已确认';
        if (r.status === 'CANCELLED') return '订单已取消，座位已释放';
        return '订单状态异常，请核查';
      });

      const receiptBannerSubtitle = computed(function () {
        const r = receipt.value;
        if (!r) return '';
        if (r.status === 'CONFIRMED') {
          return receiptContext.value === 'book'
            ? '座位已经为你锁定，请妥善保存订单号；在本页可直接取消订单。'
            : '行程有效，请妥善保存订单号；在起飞前可在本页取消订单。';
        }
        if (r.status === 'CANCELLED') return '该订单已经失效，如需出行请重新搜索并预订。';
        return '部分航段状态不一致，请查询其他订单或联系管理员。';
      });

      const receiptPrefSummary = computed(function () {
        const r = receipt.value;
        if (!r) return '';
        const pref = r.segments && r.segments.length ? r.segments[0].seatPreference : '';
        return (pref ? seatLabel(pref) + '偏好 · ' : '') + r.passengerCount + ' 位乘客';
      });

      // ------------------------------------------------------------- helpers

      function snapshotForm() {
        return {
          from: form.from,
          to: form.to,
          date: form.date,
          passengers: form.passengers,
          sort: form.sort,
          airlines: form.airlines.slice()
        };
      }

      function normalizeQuery(q) {
        return {
          from: q.from,
          to: q.to,
          date: q.date,
          passengers: Number(q.passengers),
          sort: q.sort,
          airlines: q.airlines.slice()
        };
      }

      function scrollTop() {
        window.scrollTo({ top: 0, behavior: 'smooth' });
      }

      function scrollToSearch() {
        const el = document.getElementById('search');
        if (el) el.scrollIntoView({ behavior: 'smooth', block: 'center' });
      }

      function scrollToResults() {
        if (resultsEl.value) resultsEl.value.scrollIntoView({ behavior: 'smooth', block: 'start' });
      }

      function focusModal() {
        nextTick(function () {
          if (modalEl.value) modalEl.value.focus({ preventScroll: true });
        });
      }

      function seatsSummary(trip) {
        const totals = trip.legs.map(function (leg) { return Number(leg.seats ? leg.seats.total : 0) || 0; });
        const min = Math.min.apply(null, totals);
        return totals.length > 1 ? min + ' 张起' : min + ' 张';
      }

      function tripFromCity(trip) {
        return trip && trip.legs && trip.legs.length ? trip.legs[0].origin.city : '';
      }

      function tripToCity(trip) {
        return trip && trip.legs && trip.legs.length ? trip.legs[trip.legs.length - 1].destination.city : '';
      }

      function cityCode(city) {
        if (!meta.value || !city) return '';
        const found = meta.value.cities.find(function (c) { return c.city === city; });
        return found ? found.code : '';
      }

      function sortLabel(sort) {
        return sort === 'time' ? '按总时长从短到长排序' : '按总价从低到高排序';
      }

      function seatFor(passenger, seg) {
        if (!passenger || !seg || !seg.seats) return null;
        return seg.seats.find(function (s) { return s.passportNumber === passenger.passportNumber; }) || null;
      }

      function layoverBefore(rec, index) {
        if (!rec || index <= 0 || index >= rec.segments.length) return 0;
        const prev = rec.segments[index - 1];
        const cur = rec.segments[index];
        const end = new Date(prev.arrivalAt).getTime();
        const start = new Date(cur.departureAt).getTime();
        if (!Number.isFinite(end) || !Number.isFinite(start)) return 0;
        return Math.max(0, Math.round((start - end) / 60000));
      }

      function statusText(status) {
        if (status === 'CONFIRMED') return '已确认';
        if (status === 'CANCELLED') return '已取消';
        if (status === 'PARTIALLY_CANCELLED') return '部分取消';
        return status || '—';
      }

      function routeSummary(rec) {
        const segments = rec.segments || [];
        if (!segments.length) return { fromCode: '', fromCity: '', toCode: '', toCity: '' };
        const first = segments[0];
        const last = segments[segments.length - 1];
        return {
          fromCode: first.origin.code,
          fromCity: first.origin.city,
          toCode: last.destination.code,
          toCity: last.destination.city
        };
      }

      function segDuration(seg) {
        const start = new Date(seg.departureAt).getTime();
        const end = new Date(seg.arrivalAt).getTime();
        if (!Number.isFinite(start) || !Number.isFinite(end)) return 0;
        return Math.max(0, Math.round((end - start) / 60000));
      }

      // ------------------------------------------------------- meta & health

      async function loadHealth() {
        try {
          health.value = await api('/api/health');
        } catch (e) {
          health.value = null;
        }
      }

      function initFormFromMeta(data) {
        const cities = data.cities || [];
        const names = cities.map(function (c) { return c.city; });
        let fromCity = '乌鲁木齐';
        let toCity = '昆明';
        if (!names.includes(fromCity) || !names.includes(toCity)) {
          fromCity = names.includes('北京') && names.includes('上海') ? '北京' : names[0];
          toCity = names.includes('上海') && fromCity !== '上海' ? '上海' : names.find(function (n) { return n !== fromCity; });
        }
        form.from = fromCity || '';
        form.to = toCity || '';
        let date = addDaysIso(data.today, 2);
        if (date > data.maxDate) date = data.maxDate;
        if (date < data.minDate) date = data.minDate;
        form.date = date;
        form.passengers = Math.min(Math.max(2, 1), data.maxPassengers || 9);
        form.airlines = (data.airlines || []).filter(function (a) { return a.online; }).map(function (a) { return a.code; });
        form.sort = 'price';
        formError.value = '';
      }

      async function loadMetaAndInit() {
        metaError.value = '';
        try {
          const data = await api('/api/meta');
          const hasOnline = data.airlines && data.airlines.some(function (a) { return a.online; });
          if (!data.cities || data.cities.length < 2 || !hasOnline) {
            meta.value = null;
            metaError.value = '航空公司服务暂不可用，请确认三家航空公司服务器已启动（默认端口 8101-8103）后重试。';
            return;
          }
          meta.value = data;
          initFormFromMeta(data);
          loadHealth();
          await submitSearch({ initial: true });
        } catch (e) {
          meta.value = null;
          metaError.value = e.message || '无法连接协调服务器，请稍后重试';
        }
      }

      // ------------------------------------------------------------- search

      async function runSearch(query, options) {
        const opts = options || {};
        const silent = !!opts.silent;
        const params = new URLSearchParams({
          from: query.from,
          to: query.to,
          date: query.date,
          passengers: String(query.passengers),
          sort: query.sort,
          airlines: query.airlines.join(',')
        });
        if (!silent) {
          searching.value = true;
          searchError.value = '';
          results.value = null;
        }
        try {
          const data = await api('/api/trips?' + params.toString());
          results.value = data;
          lastQuery.value = normalizeQuery(query);
          if (!silent) {
            visibleCount.value = RESULT_PAGE_SIZE;
            if (opts.scroll) {
              nextTick(scrollToResults);
            }
          }
        } catch (e) {
          if (!silent) {
            searchError.value = e.message || '查询失败，请稍后重试';
            results.value = null;
          }
        } finally {
          if (!silent) searching.value = false;
        }
      }

      async function submitSearch(opts) {
        const options = opts && opts.initial ? opts : {};
        if (searching.value || !meta.value) return;
        formError.value = '';
        if (!form.from || !form.to) {
          formError.value = '请选择出发城市和到达城市';
          return;
        }
        if (form.from === form.to) {
          formError.value = '出发城市和到达城市不能相同';
          return;
        }
        if (!form.date) {
          formError.value = '请选择出发日期';
          return;
        }
        if (form.date < meta.value.minDate || form.date > meta.value.maxDate) {
          formError.value = '出发日期需在 ' + meta.value.minDate + ' 至 ' + meta.value.maxDate + ' 之间';
          return;
        }
        if (!form.airlines.length) {
          formError.value = '请至少选择一家航空公司';
          return;
        }
        const query = snapshotForm();
        await runSearch(query, { scroll: !options.initial });
      }

      async function quickSort(sort) {
        form.sort = sort;
        if (searching.value || !lastQuery.value) return;
        const q = normalizeQuery(lastQuery.value);
        q.sort = sort;
        await runSearch(q, { scroll: false });
      }

      function setFormSort(sort) {
        if (form.sort === sort) return;
        form.sort = sort;
        formError.value = '';
        // 已经搜索过结果时，点击排序偏好立即用当前条件重新查询（排序在服务端完成），
        // 不需要用户再手动点一次“搜索航班”。
        if (!searching.value && meta.value && lastQuery.value) {
          submitSearch();
        }
      }

      function swapCities() {
        const tmp = form.from;
        form.from = form.to;
        form.to = tmp;
        formError.value = '';
      }

      function changePassengers(delta) {
        if (!meta.value) return;
        const next = form.passengers + delta;
        form.passengers = Math.min(Math.max(next, 1), meta.value.maxPassengers);
        formError.value = '';
      }

      function toggleAllAirlines() {
        if (!meta.value) return;
        const online = meta.value.airlines.filter(function (a) { return a.online; }).map(function (a) { return a.code; });
        form.airlines = allAirlinesSelected.value ? [] : online;
      }

      function tryDateOffset(days) {
        if (!meta.value || !results.value) return;
        let candidate = addDaysIso(results.value.query.date, days);
        if (candidate > meta.value.maxDate) candidate = meta.value.maxDate;
        if (candidate < meta.value.minDate) candidate = meta.value.minDate;
        if (candidate === form.date) {
          showToast('已经到达可查询日期范围的边界', 'info');
          return;
        }
        form.date = candidate;
        submitSearch();
      }

      function selectAllAndSearch() {
        if (!meta.value) return;
        form.airlines = meta.value.airlines.filter(function (a) { return a.online; }).map(function (a) { return a.code; });
        submitSearch();
      }

      async function refreshResultsSilently() {
        if (searching.value || !lastQuery.value) return;
        const q = normalizeQuery(lastQuery.value);
        q.sort = form.sort;
        await runSearch(q, { silent: true });
      }

      // ------------------------------------------------------------ booking

      function openBooking(trip) {
        bookingTrip.value = JSON.parse(JSON.stringify(trip));
        const base = lastQuery.value ? normalizeQuery(lastQuery.value) : snapshotForm();
        bookingQuery.value = { from: base.from, to: base.to, date: trip.date, passengers: trip.passengerCount, sort: base.sort, airlines: base.airlines.slice() };
        bookingPassengers.value = Array.from({ length: trip.passengerCount }, function () {
          return { name: '', passportNumber: '' };
        });
        bookingAttempted.value = false;
        bookingError.value = '';
        bookingSubmitting.value = false;
        bookingView.value = 'book';
        receipt.value = null;
        receiptContext.value = 'book';
        cancelConfirm.value = false;
        receiptActionError.value = '';
        const firstEnabled = seatOptions.value.find(function (o) { return o.enabled; });
        seatPref.value = firstEnabled ? firstEnabled.code : '';
        bookingOpen.value = true;
        focusModal();
      }

      async function submitBooking() {
        if (bookingSubmitting.value || !bookingTrip.value) return;
        bookingAttempted.value = true;
        bookingError.value = '';
        if (!seatPref.value) {
          bookingError.value = '请选择一种座位偏好';
          return;
        }
        const passengers = bookingPassengers.value.map(function (p) {
          return {
            name: String(p.name || '').trim(),
            passportNumber: String(p.passportNumber || '').trim().toUpperCase()
          };
        });
        for (let i = 0; i < passengers.length; i++) {
          if (!validName(passengers[i].name)) {
            bookingError.value = '请检查第 ' + (i + 1) + ' 位乘客的姓名（2-64 个字符，仅限文字、字母与 · - \' .）';
            return;
          }
          if (!validPassport(passengers[i].passportNumber)) {
            bookingError.value = '第 ' + (i + 1) + ' 位乘客的证件号码格式不正确（5-20 位字母或数字）';
            return;
          }
        }
        const seen = new Set();
        for (let i = 0; i < passengers.length; i++) {
          const passport = passengers[i].passportNumber;
          if (seen.has(passport)) {
            bookingError.value = '证件号码 ' + passport + ' 重复，请检查第 ' + (i + 1) + ' 位乘客';
            return;
          }
          seen.add(passport);
        }

        bookingSubmitting.value = true;
        try {
          const payload = {
            date: bookingQuery.value.date,
            legs: bookingTrip.value.legs.map(function (leg) {
              return { airlineCode: leg.airlineCode, flightNumber: leg.flightNumber };
            }),
            passengers: passengers,
            seatPreference: seatPref.value
          };
          const data = await api('/api/bookings', { method: 'POST', body: JSON.stringify(payload) });
          receipt.value = data;
          receiptContext.value = 'book';
          receiptPassport.value = passengers[0].passportNumber;
          cancelConfirm.value = false;
          receiptActionError.value = '';
          copied.value = false;
          showToast('预订成功，座位已锁定', 'success');
          focusModal();
        } catch (e) {
          bookingError.value = e.message || '预订提交失败，请稍后重试';
          focusModal();
        } finally {
          bookingSubmitting.value = false;
        }
      }

      function closeModal() {
        if (bookingSubmitting.value || cancelling.value || lookupLoading.value) return;
        const hadReceipt = !!receipt.value;
        bookingOpen.value = false;
        if (hadReceipt && lastQuery.value) {
          refreshResultsSilently();
        }
      }

      async function confirmCancel() {
        if (cancelling.value || !receipt.value) return;
        cancelling.value = true;
        receiptActionError.value = '';
        try {
          const ref = encodeURIComponent(receipt.value.bookingRef);
          const data = await api('/api/bookings/' + ref + '/cancel', {
            method: 'POST',
            body: JSON.stringify({ passportNumber: receiptPassport.value })
          });
          receipt.value = data;
          cancelConfirm.value = false;
          showToast('预订已取消，全部航段座位已释放', 'success');
          focusModal();
        } catch (e) {
          receiptActionError.value = e.message || '取消失败，请稍后重试';
          cancelConfirm.value = false;
          focusModal();
        } finally {
          cancelling.value = false;
        }
      }

      function finishReceipt() {
        if (cancelling.value) return;
        if (receiptContext.value === 'lookup') {
          resetLookup();
        } else {
          closeModal();
        }
      }

      function printReceipt() {
        window.print();
      }

      async function copyRef() {
        const text = receipt.value ? receipt.value.bookingRef : '';
        if (!text) return;
        try {
          if (navigator.clipboard && window.isSecureContext) {
            await navigator.clipboard.writeText(text);
          } else {
            const area = document.createElement('textarea');
            area.value = text;
            area.style.position = 'fixed';
            area.style.opacity = '0';
            document.body.appendChild(area);
            area.select();
            document.execCommand('copy');
            area.remove();
          }
          copied.value = true;
          showToast('预订编号已复制', 'success');
          setTimeout(function () { copied.value = false; }, 2000);
        } catch (e) {
          showToast('复制失败，请手动选择预订编号复制', 'error');
        }
      }

      // ------------------------------------------------- lookup / manage

      function openLookup() {
        bookingView.value = 'lookup';
        bookingTrip.value = null;
        bookingQuery.value = null;
        bookingPassengers.value = [];
        receipt.value = null;
        receiptContext.value = 'lookup';
        receiptPassport.value = '';
        cancelConfirm.value = false;
        receiptActionError.value = '';
        copied.value = false;
        lookupRef.value = '';
        lookupPassport.value = '';
        lookupError.value = '';
        lookupLoading.value = false;
        bookingOpen.value = true;
        focusModal();
      }

      function resetLookup() {
        receipt.value = null;
        receiptContext.value = 'lookup';
        cancelConfirm.value = false;
        receiptActionError.value = '';
        copied.value = false;
        lookupError.value = '';
        focusModal();
      }

      async function queryBooking() {
        if (lookupLoading.value) return;
        lookupError.value = '';
        const refValue = String(lookupRef.value || '').trim().toUpperCase();
        const passValue = String(lookupPassport.value || '').trim().toUpperCase();
        if (!refValue) {
          lookupError.value = '请输入预订编号';
          return;
        }
        if (!passValue) {
          lookupError.value = '请输入证件号码';
          return;
        }
        lookupLoading.value = true;
        try {
          const data = await api('/api/bookings/' + encodeURIComponent(refValue)
            + '?passport=' + encodeURIComponent(passValue));
          receipt.value = data;
          receiptContext.value = 'lookup';
          receiptPassport.value = passValue;
          cancelConfirm.value = false;
          receiptActionError.value = '';
          copied.value = false;
          focusModal();
        } catch (e) {
          lookupError.value = e.message || '查询失败，请稍后重试';
        } finally {
          lookupLoading.value = false;
        }
      }

      // ------------------------------------------------- lifecycle & watch

      function onKeydown(event) {
        if (event.key === 'Escape' && bookingOpen.value) {
          closeModal();
        }
      }

      watch(bookingOpen, function (open) {
        document.body.classList.toggle('modal-open', !!open);
      });

      let healthTimer = null;
      onMounted(function () {
        loadMetaAndInit();
        window.addEventListener('keydown', onKeydown);
        healthTimer = setInterval(loadHealth, 30000);
      });
      onBeforeUnmount(function () {
        window.removeEventListener('keydown', onKeydown);
        clearInterval(healthTimer);
        clearTimeout(toastTimer);
      });

      return {
        RESULT_PAGE_SIZE: RESULT_PAGE_SIZE,
        meta: meta,
        metaError: metaError,
        health: health,
        resultsEl: resultsEl,
        modalEl: modalEl,
        form: form,
        formError: formError,
        searching: searching,
        searchError: searchError,
        results: results,
        visibleCount: visibleCount,
        bookingOpen: bookingOpen,
        bookingView: bookingView,
        bookingTrip: bookingTrip,
        bookingQuery: bookingQuery,
        bookingPassengers: bookingPassengers,
        seatPref: seatPref,
        bookingAttempted: bookingAttempted,
        bookingError: bookingError,
        bookingSubmitting: bookingSubmitting,
        receipt: receipt,
        receiptContext: receiptContext,
        cancelConfirm: cancelConfirm,
        cancelling: cancelling,
        receiptActionError: receiptActionError,
        copied: copied,
        lookupRef: lookupRef,
        lookupPassport: lookupPassport,
        lookupError: lookupError,
        lookupLoading: lookupLoading,
        toast: toast,
        healthText: healthText,
        healthClass: healthClass,
        healthTitle: healthTitle,
        allAirlinesSelected: allAirlinesSelected,
        visibleWarnings: visibleWarnings,
        visibleTrips: visibleTrips,
        hasMoreTrips: hasMoreTrips,
        resultsCountText: resultsCountText,
        seatOptions: seatOptions,
        noSeatPreferenceAvailable: noSeatPreferenceAvailable,
        modalTitle: modalTitle,
        receiptTitle: receiptTitle,
        receiptBannerSubtitle: receiptBannerSubtitle,
        receiptPrefSummary: receiptPrefSummary,
        loadMetaAndInit: loadMetaAndInit,
        scrollTop: scrollTop,
        scrollToSearch: scrollToSearch,
        scrollToResults: scrollToResults,
        submitSearch: submitSearch,
        quickSort: quickSort,
        setFormSort: setFormSort,
        swapCities: swapCities,
        changePassengers: changePassengers,
        toggleAllAirlines: toggleAllAirlines,
        tryDateOffset: tryDateOffset,
        selectAllAndSearch: selectAllAndSearch,
        openBooking: openBooking,
        submitBooking: submitBooking,
        closeModal: closeModal,
        confirmCancel: confirmCancel,
        finishReceipt: finishReceipt,
        printReceipt: printReceipt,
        copyRef: copyRef,
        openLookup: openLookup,
        resetLookup: resetLookup,
        queryBooking: queryBooking,
        formatMoney: formatMoney,
        trimZero: trimZero,
        hm: hm,
        formatDuration: formatDuration,
        formatDateCN: formatDateCN,
        formatDateLong: formatDateLong,
        formatDateTime: formatDateTime,
        pad2: pad2,
        seatLabel: seatLabel,
        airlineClass: airlineClass,
        maskPassport: maskPassport,
        validName: validName,
        validPassport: validPassport,
        seatsSummary: seatsSummary,
        tripFromCity: tripFromCity,
        tripToCity: tripToCity,
        cityCode: cityCode,
        sortLabel: sortLabel,
        seatFor: seatFor,
        layoverBefore: layoverBefore,
        statusText: statusText,
        routeSummary: routeSummary,
        segDuration: segDuration
      };
    }
  }).mount('#app');
})();
