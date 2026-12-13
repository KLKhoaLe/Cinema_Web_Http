// HTTP CLIENT: chỉ hiển thị giao diện, gửi request tới HTTP server (/api/...).
// Không biết gì về RMI hay file lưu trữ.
"use strict";

const $ = (id) => document.getElementById(id);
const money = (v) => new Intl.NumberFormat("vi-VN").format(v) + " đ";
const DAYS = ["Chủ Nhật", "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy"];
const pad = (n) => String(n).padStart(2, "0");
const dateKey = (iso) => iso.slice(0, 10);
const hhmm = (iso) => iso.slice(11, 16);
const ddmm = (iso) => iso.slice(8, 10) + "/" + iso.slice(5, 7);
const dayLabel = (key) => { const d = new Date(key + "T00:00"); return `${DAYS[d.getDay()]}, ${ddmm(key)}`; };
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

const state = {
  me: null, movies: new Map(), shows: [], rooms: [], date: null, movieId: null, showId: null,
  seatMap: null, selected: new Set(), requestId: null, timer: null, busy: false,
  adminTab: "movies", lastShowId: null, adminShowDate: "",
};

// ---------------- Gọi API ----------------
async function api(path, data) {
  const opt = { credentials: "same-origin", headers: {} };
  if (data) {
    opt.method = "POST";
    opt.headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
    opt.body = new URLSearchParams(data).toString();
  }
  let res;
  try { res = await fetch(path, opt); }
  catch { throw Object.assign(new Error("Không kết nối được HTTP server."), { code: "HTTP_DOWN" }); }
  const body = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = Object.assign(new Error(body.error?.message || "Lỗi " + res.status), { code: body.error?.code, status: res.status });
    if (res.status === 401 && path !== "/api/login") showAuth();
    throw err;
  }
  return body;
}

function toast(msg, bad = false) {
  const t = $("toast");
  t.textContent = msg;
  t.className = "toast show" + (bad ? " bad" : "");
  clearTimeout(toast.h);
  toast.h = setTimeout(() => (t.className = "toast"), 3200);
}

function synced(ok, msg) {
  const s = $("syncInfo");
  const now = new Date();
  s.textContent = ok ? `Đã đồng bộ lúc ${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}` : msg;
  s.className = "sync" + (ok ? "" : " bad");
}

function newRequestId() {
  // crypto.randomUUID chỉ có trên HTTPS/localhost -> dùng getRandomValues (chạy được qua IP LAN).
  const b = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(b, (x) => x.toString(16).padStart(2, "0")).join("");
}

// ---------------- Đăng nhập / đăng ký ----------------
function showAuth() {
  stopPolling();
  state.me = null;
  $("app").classList.add("hidden");
  $("auth").classList.remove("hidden");
}

document.querySelectorAll(".tab").forEach((tab) => tab.addEventListener("click", () => {
  document.querySelectorAll(".tab").forEach((t) => t.classList.toggle("active", t === tab));
  $("loginForm").classList.toggle("hidden", tab.dataset.tab !== "login");
  $("registerForm").classList.toggle("hidden", tab.dataset.tab !== "register");
  $("authError").textContent = "";
}));

async function submitAuth(form, path) {
  const btn = form.querySelector("button");
  btn.disabled = true;
  $("authError").textContent = "";
  try {
    state.me = await api(path, Object.fromEntries(new FormData(form)));
    form.reset();
    await enterApp();
  } catch (e) {
    $("authError").textContent = e.message;
  } finally {
    btn.disabled = false;
  }
}
$("loginForm").addEventListener("submit", (e) => { e.preventDefault(); submitAuth(e.target, "/api/login"); });
$("registerForm").addEventListener("submit", (e) => { e.preventDefault(); submitAuth(e.target, "/api/register"); });

$("logoutBtn").addEventListener("click", async () => {
  try { await api("/api/logout", {}); } catch { /* bỏ qua */ }
  showAuth();
});

// ---------------- Vào ứng dụng ----------------
async function loadCatalog() {
  const data = await api("/api/catalog");
  state.movies = new Map(data.movies.map((m) => [m.id, m]));
  state.shows = data.showtimes;
  // Chỉ liệt kê những ngày còn ít nhất một suất đang mở bán (bỏ ngày đã qua / hết suất).
  const dates = [...new Set(state.shows.filter((s) => !isClosed(s)).map((s) => dateKey(s.startsAt)))].sort();
  const prevDate = state.date;
  $("dateSelect").innerHTML = dates.length
    ? dates.map((d) => `<option value="${d}">${dayLabel(d)}</option>`).join("")
    : `<option value="">Chưa có lịch chiếu</option>`;
  state.date = dates.includes(prevDate) ? prevDate : (dates[0] || null);
  $("dateSelect").value = state.date || "";
}

async function enterApp() {
  $("auth").classList.add("hidden");
  $("app").classList.remove("hidden");
  $("userName").textContent = state.me.displayName + (state.me.admin ? " (Admin)" : "");
  $("adminNavBtn").classList.toggle("hidden", !state.me.admin);
  await loadCatalog();
  state.movieId = state.showId = null;
  switchView("booking");
  renderMovies();
  renderDetail();
  synced(true);
  startPolling();
}

document.querySelectorAll(".btn.nav").forEach((b) => b.addEventListener("click", () => switchView(b.dataset.view)));

function switchView(view) {
  if (view === "admin" && !state.me?.admin) return;
  document.querySelectorAll(".btn.nav").forEach((b) => b.classList.toggle("active", b.dataset.view === view));
  $("bookingView").classList.toggle("hidden", view !== "booking");
  $("ticketsView").classList.toggle("hidden", view !== "tickets");
  $("adminView").classList.toggle("hidden", view !== "admin");
  if (view === "tickets") loadTickets();
  if (view === "admin") loadAdmin();
}

// ---------------- Danh sách phim ----------------
$("search").addEventListener("input", renderMovies);
$("dateSelect").addEventListener("change", (e) => {
  state.date = e.target.value;
  state.showId = null;
  renderMovies();
  renderDetail();
});

function showsOf(movieId) {
  return state.shows.filter((s) => s.movieId === movieId && dateKey(s.startsAt) === state.date);
}

// Suất còn mở bán của phim trong ngày đang chọn.
function openShowsOf(movieId) {
  return showsOf(movieId).filter((s) => !isClosed(s));
}

function poster(m) {
  return `<div class="poster" style="background:linear-gradient(160deg, ${esc(m.color)}, #1d2a30)">
    <span class="tag">CINEMA ORIGINAL</span>
    <div><div class="num">${esc(m.id.slice(1))}</div><div class="genre">${esc(m.genre)}</div></div></div>`;
}

function renderMovies() {
  const q = $("search").value.trim().toLowerCase();
  // Phim không có suất (còn mở bán) trong ngày đang chọn thì không hiển thị.
  const list = [...state.movies.values()].filter((m) =>
    openShowsOf(m.id).length > 0 && (!q || (m.title + " " + m.genre).toLowerCase().includes(q)));
  $("movieList").innerHTML = list.length ? list.map((m) => `
    <div class="movie ${m.id === state.movieId ? "active" : ""}" data-id="${esc(m.id)}">
      ${poster(m)}
      <div>
        <h3>${esc(m.title)}</h3>
        <div class="meta">${esc(m.genre)}</div>
        <div class="meta">${m.minutes} phút / ${esc(m.rating)}</div>
        <div class="count">${openShowsOf(m.id).length} suất chiếu</div>
      </div>
    </div>`).join("") : `<div class="panel empty">${q ? "Không có phim phù hợp." : "Ngày này chưa có suất chiếu."}</div>`;
  $("movieList").querySelectorAll(".movie").forEach((el) => el.addEventListener("click", () => {
    state.movieId = el.dataset.id;
    state.showId = null;
    renderMovies();
    renderDetail();
  }));
}

// ---------------- Chi tiết phim + suất chiếu ----------------
function isClosed(show) {
  return new Date(show.startsAt).getTime() - 5 * 60000 <= Date.now();
}

function renderDetail() {
  const m = state.movies.get(state.movieId);
  const valid = m && openShowsOf(m.id).length > 0;
  $("emptyPick").classList.toggle("hidden", valid);
  $("movieDetail").classList.toggle("hidden", !valid);
  if (!valid) { state.movieId = null; selectShow(null); return; }
  $("mTitle").textContent = m.title;
  $("mMeta").textContent = `${m.genre}  •  ${m.minutes} phút  •  ${m.rating}`;
  $("mDesc").textContent = m.description;
  $("showList").innerHTML = showsOf(m.id).map((s) => `
    <button type="button" class="btn ${s.id === state.showId ? "active" : ""}" data-id="${esc(s.id)}" ${isClosed(s) ? "disabled title='Đã ngừng bán'" : ""}>
      ${hhmm(s.startsAt)} · ${esc(s.room)}</button>`).join("");
  $("showList").querySelectorAll("button").forEach((b) => b.addEventListener("click", () => {
    selectShow(b.dataset.id);
    renderDetail();
  }));
  if (!state.showId) selectShow(null);
}

async function selectShow(id) {
  if (id !== state.showId) { state.selected.clear(); state.requestId = null; }
  state.showId = id;
  state.seatMap = null;
  $("seatPanel").classList.toggle("hidden", !id);
  $("summary").classList.toggle("hidden", !id);
  if (id) await refreshSeats();
}

// ---------------- Sơ đồ ghế ----------------
async function refreshSeats() {
  const id = state.showId;
  if (!id) return;
  try {
    const map = await api("/api/seatmap?showtimeId=" + encodeURIComponent(id));
    if (id !== state.showId) return; // người dùng đã đổi suất trong lúc chờ
    const changed = !state.seatMap || state.seatMap.revision !== map.revision;
    state.seatMap = map;
    const lost = [...state.selected].filter((s) => map.booked.includes(s));
    if (lost.length) {
      lost.forEach((s) => state.selected.delete(s));
      toast(`Ghế ${lost.join(", ")} vừa được người khác đặt.`, true);
    }
    if (changed || lost.length) renderSeats();
    synced(true);
  } catch (e) {
    synced(false, e.message);
  }
}

function seatTypeOf(show, rowIdx) {
  if (show.rows >= 3 && rowIdx === show.rows - 1) return "COUPLE";
  if ((show.rows >= 4 && rowIdx >= 2 && rowIdx < show.rows - 1) || (show.rows === 3 && rowIdx === 1)) return "VIP";
  return "NORMAL";
}

function seatPriceOf(map, seat) {
  const rowIdx = seat.charCodeAt(0) - 65;
  const type = seatTypeOf(map.showtime, rowIdx);
  if (type === "VIP") return map.vipPrice ?? map.showtime.price;
  if (type === "COUPLE") return map.couplePrice ?? map.showtime.price;
  return map.normalPrice ?? map.showtime.price;
}

function renderSeats() {
  const map = state.seatMap;
  const show = map.showtime;
  const grid = $("seatGrid");
  grid.style.gridTemplateColumns = `repeat(${show.columns}, 1fr)`;
  let html = "";
  for (let r = 0; r < show.rows; r++) {
    const type = seatTypeOf(show, r);
    const cls = type === "VIP" ? "vip" : type === "COUPLE" ? "couple" : "";
    for (let c = 1; c <= show.columns; c++) {
      const seat = String.fromCharCode(65 + r) + c;
      const taken = map.booked.includes(seat);
      html += `<button type="button" class="seat ${cls} ${state.selected.has(seat) ? "sel" : ""}" data-seat="${seat}" ${taken ? "disabled" : ""}>${seat}</button>`;
    }
  }
  grid.innerHTML = html;
  grid.querySelectorAll(".seat").forEach((b) => b.addEventListener("click", () => toggleSeat(b.dataset.seat)));
  const np = map.normalPrice ?? show.price;
  const vp = map.vipPrice ?? show.price;
  const cp = map.couplePrice ?? show.price;
  $("showInfo").textContent = `${ddmm(show.startsAt)} • ${hhmm(show.startsAt)} / ${show.room} / Thường ${money(np)} • VIP ${money(vp)} • Đôi ${money(cp)}`;
  renderSummary();
}

function toggleSeat(seat) {
  if (state.selected.has(seat)) state.selected.delete(seat);
  else if (state.selected.size >= 6) return toast("Mỗi đơn tối đa 6 ghế.", true);
  else state.selected.add(seat);
  state.requestId = null; // đổi lựa chọn -> yêu cầu mới
  renderSeats();
}

function renderSummary() {
  const seats = [...state.selected].sort();
  const total = state.seatMap ? seats.reduce((sum, s) => sum + seatPriceOf(state.seatMap, s), 0) : 0;
  $("sumSeats").textContent = "Ghế: " + (seats.length ? seats.join(", ") : "—");
  $("sumTotal").textContent = money(total);
  $("bookBtn").disabled = !seats.length || state.busy;
}

$("bookBtn").addEventListener("click", async () => {
  if (!state.selected.size || state.busy) return;
  state.busy = true;
  renderSummary();
  state.requestId ||= newRequestId(); // giữ nguyên khi bấm lại -> server không tạo trùng đơn
  try {
    const b = await api("/api/book", {
      showtimeId: state.showId, seats: [...state.selected].sort().join(","), requestId: state.requestId,
    });
    toast(`Đặt vé thành công! Mã vé ${b.id.slice(0, 11)}… • ${money(b.total)}`);
    state.selected.clear();
    state.requestId = null;
  } catch (e) {
    toast(e.message, true);
    if (e.code === "SEAT_TAKEN") state.requestId = null;
  } finally {
    state.busy = false;
    state.seatMap = null;
    await refreshSeats();
  }
});

// Làm mới sơ đồ ghế định kỳ: người khác đặt -> thấy ngay trong vài giây.
function startPolling() {
  stopPolling();
  state.timer = setInterval(() => { if (!document.hidden && !state.busy) refreshSeats(); }, 2500);
}
function stopPolling() { clearInterval(state.timer); state.timer = null; }

// ---------------- Vé của tôi ----------------
// Trạng thái vé:
//  - Đã hủy       : người dùng đã hủy.
//  - Hết hiệu lực : suất chiếu đã kết thúc (giờ chiếu + thời lượng phim đã qua).
//  - Đang chiếu   : phim đang chiếu.
//  - Hiệu lực     : suất chiếu chưa bắt đầu.
function ticketStatus(b, show, movie) {
  if (b.cancelled) return { label: "Đã hủy", css: "cancelled", order: 3 };
  if (!show) return { label: "Hết hiệu lực", css: "expired", order: 2 };
  const start = new Date(show.startsAt).getTime();
  const end = start + (movie ? movie.minutes : 0) * 60000;
  const now = Date.now();
  if (now >= end) return { label: "Hết hiệu lực", css: "expired", order: 2 };
  if (now >= start) return { label: "Đang chiếu", css: "playing", order: 1 };
  return { label: "Hiệu lực", css: "", order: 0 };
}

async function loadTickets() {
  const box = $("ticketList");
  box.innerHTML = `<div class="muted">Đang tải...</div>`;
  try {
    const list = await api("/api/bookings");
    synced(true);
    if (!list.length) { box.innerHTML = `<div class="panel empty">Bạn chưa có vé nào.</div>`; return; }
    // Vé còn hiệu lực / đang chiếu lên đầu, sau đó vé hết hiệu lực, cuối cùng vé đã hủy.
    const items = list.map((b) => {
      const show = state.shows.find((s) => s.id === b.showtimeId);
      const movie = show && state.movies.get(show.movieId);
      return { b, show, movie, status: ticketStatus(b, show, movie) };
    }).sort((x, y) => x.status.order - y.status.order);
    box.innerHTML = items.map(({ b, show, movie, status }) => {
      const canCancel = !b.cancelled && show && new Date(show.startsAt).getTime() - 30 * 60000 > Date.now();
      return `<div class="ticket ${status.css}">
        <div class="row" style="margin:0"><h3>${esc(movie ? movie.title : b.showtimeId)}</h3>
          <span class="badge ${status.css}">${status.label}</span></div>
        <div class="muted">${show ? `${dayLabel(dateKey(show.startsAt))} • ${hhmm(show.startsAt)} • ${esc(show.room)}` : ""}</div>
        <div>Ghế: <b>${b.seats.map(esc).join(", ")}</b></div>
        <div class="muted small">Mã: ${esc(b.id)}</div>
        <div class="row"><b>${money(b.total)}</b>
          ${canCancel ? `<button type="button" class="btn danger" data-id="${esc(b.id)}">Hủy vé</button>` : ""}</div>
      </div>`;
    }).join("");
    box.querySelectorAll("button[data-id]").forEach((btn) => btn.addEventListener("click", () => cancel(btn)));
  } catch (e) {
    box.innerHTML = `<div class="panel empty">${esc(e.message)}</div>`;
  }
}

async function cancel(btn) {
  if (!confirm("Hủy vé này?")) return;
  btn.disabled = true;
  try {
    await api("/api/cancel", { bookingId: btn.dataset.id });
    toast("Đã hủy vé.");
  } catch (e) {
    toast(e.message, true);
  }
  loadTickets();
}

// ---------------- Quản trị (Admin) ----------------
const CLEANUP_MINUTES = 15;

function calcEndTimeStr(startsAtIso, movieMinutes) {
  const d = new Date(startsAtIso);
  if (isNaN(d.getTime())) return "";
  d.setMinutes(d.getMinutes() + (movieMinutes || 120) + CLEANUP_MINUTES);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function updateShowEndPreview() {
  const f = $("addShowForm");
  const m = state.movies.get(f.movieId.value);
  const start = f.startsAt.value;
  if (!m || !start) { $("showEndPreview").textContent = ""; return; }
  const end = calcEndTimeStr(start, m.minutes);
  $("showEndPreview").textContent = end
    ? `Giờ kết thúc dự kiến: ${end} (thời lượng ${m.minutes} phút + ${CLEANUP_MINUTES} phút dọn phòng)`
    : "";
}

document.querySelectorAll(".btn.admin-tab").forEach((b) => b.addEventListener("click", () => {
  state.adminTab = b.dataset.atab;
  document.querySelectorAll(".btn.admin-tab").forEach((t) => t.classList.toggle("active", t === b));
  $("adminMoviesTab").classList.toggle("hidden", state.adminTab !== "movies");
  $("adminShowsTab").classList.toggle("hidden", state.adminTab !== "shows");
  $("adminRoomsTab").classList.toggle("hidden", state.adminTab !== "rooms");
  $("adminPricingTab").classList.toggle("hidden", state.adminTab !== "pricing");
  $("adminBookingsTab").classList.toggle("hidden", state.adminTab !== "bookings");
  if (state.adminTab === "pricing") loadPricing();
  if (state.adminTab === "bookings") loadAdminBookings();
}));

async function loadAdmin() {
  try {
    const [stats, rooms] = await Promise.all([api("/api/admin/stats"), api("/api/admin/rooms"), loadCatalog()]);
    state.rooms = rooms;
    $("adminStats").innerHTML = `
      <div class="stat-card"><div class="label">Tổng số phim</div><div class="val">${stats.movieCount}</div></div>
      <div class="stat-card"><div class="label">Suất chiếu</div><div class="val">${stats.showtimeCount}</div></div>
      <div class="stat-card"><div class="label">Vé hiệu lực</div><div class="val">${stats.activeBookingCount}</div></div>
      <div class="stat-card"><div class="label">Vé đã hủy</div><div class="val">${stats.cancelledBookingCount}</div></div>
      <div class="stat-card"><div class="label">Doanh thu</div><div class="val">${money(stats.totalRevenue)}</div></div>`;
    renderAdminMovies();
    renderAdminRooms();
    renderAdminShows();
    updateShowEndPreview();
    if (state.adminTab === "pricing") await loadPricing();
    if (state.adminTab === "bookings") await loadAdminBookings();
    synced(true);
  } catch (e) {
    toast(e.message, true);
  }
}

function renderAdminRooms() {
  const prevRoom = $("adminShowRoom").value;
  $("adminShowRoom").innerHTML = state.rooms.map((r) => `<option value="${esc(r)}">${esc(r)}</option>`).join("");
  if (state.rooms.includes(prevRoom)) $("adminShowRoom").value = prevRoom;

  const nextNum = state.rooms.length + 1;
  $("newRoomInput").value = `Phòng ${pad(nextNum)}`;

  $("adminRoomList").innerHTML = state.rooms.map((r) => {
    const showCount = state.shows.filter((s) => s.room === r).length;
    return `<div class="admin-item">
      <div>
        <b>${esc(r)}</b>
        <div class="muted small">${showCount} suất chiếu đang dùng phòng này</div>
      </div>
      <button type="button" class="btn danger" data-del-room="${esc(r)}">Xóa phòng</button>
    </div>`;
  }).join("");

  $("adminRoomList").querySelectorAll("[data-del-room]").forEach((btn) => btn.addEventListener("click", async () => {
    if (!confirm(`Xóa "${btn.dataset.delRoom}"?`)) return;
    btn.disabled = true;
    try {
      await api("/api/admin/rooms/delete", { room: btn.dataset.delRoom });
      toast(`Đã xóa ${btn.dataset.delRoom}.`);
      await refreshAfterAdminChange();
    } catch (e) {
      toast(e.message, true);
      btn.disabled = false;
    }
  }));
}

function openModal(id) {
  $(id).classList.remove("hidden");
}
function closeModal(id) {
  $(id).classList.add("hidden");
}
document.querySelectorAll("[data-close-modal]").forEach((btn) =>
  btn.addEventListener("click", () => closeModal(btn.dataset.closeModal)));
document.querySelectorAll(".modal").forEach((m) =>
  m.addEventListener("click", (e) => { if (e.target === m) closeModal(m.id); }));
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") document.querySelectorAll(".modal:not(.hidden)").forEach((m) => closeModal(m.id));
});

$("openAddMovieBtn").addEventListener("click", () => {
  resetMovieForm();
  openModal("movieModal");
});
$("openAddShowBtn").addEventListener("click", () => {
  resetShowForm();
  openModal("showModal");
});
$("openAddRoomBtn").addEventListener("click", () => {
  $("newRoomInput").value = `Phòng ${pad(state.rooms.length + 1)}`;
  openModal("roomModal");
});

function renderAdminMovies() {
  const movies = [...state.movies.values()];
  $("adminShowMovie").innerHTML = movies.map((m) => `<option value="${esc(m.id)}">${esc(m.id)} · ${esc(m.title)}</option>`).join("");
  $("adminMovieList").innerHTML = movies.length ? movies.map((m) => `
    <div class="admin-item">
      <div class="info">
        <div class="swatch" style="background:${esc(m.color)}"></div>
        <div>
          <b>${esc(m.id)} · ${esc(m.title)}</b>
          <div class="muted small">${esc(m.genre)} • ${m.minutes} phút • ${esc(m.rating)}</div>
        </div>
      </div>
      <div class="actions">
        <button type="button" class="btn" data-edit-movie="${esc(m.id)}">Sửa</button>
        <button type="button" class="btn danger" data-del-movie="${esc(m.id)}">Xóa phim</button>
      </div>
    </div>`).join("") : `<div class="panel empty">Chưa có phim nào.</div>`;
  $("adminMovieList").querySelectorAll("[data-edit-movie]").forEach((btn) => btn.addEventListener("click", () => {
    const m = state.movies.get(btn.dataset.editMovie);
    if (!m) return;
    const f = $("addMovieForm");
    f.movieId.value = m.id;
    f.title.value = m.title;
    f.genre.value = m.genre;
    f.minutes.value = m.minutes;
    f.rating.value = m.rating;
    f.color.value = m.color;
    f.description.value = m.description || "";
    $("movieFormTitle").textContent = `Sửa phim (${m.id})`;
    $("movieFormSubmit").textContent = "Lưu thay đổi";
    openModal("movieModal");
  }));
  $("adminMovieList").querySelectorAll("[data-del-movie]").forEach((btn) => btn.addEventListener("click", async () => {
    if (!confirm(`Xóa phim ${btn.dataset.delMovie}?`)) return;
    btn.disabled = true;
    try {
      await api("/api/admin/movies/delete", { movieId: btn.dataset.delMovie });
      toast("Đã xóa phim.");
      await refreshAfterAdminChange();
    } catch (e) {
      toast(e.message, true);
      btn.disabled = false;
    }
  }));
}

function renderAdminShows() {
  let list = state.adminShowDate
    ? state.shows.filter((s) => dateKey(s.startsAt) === state.adminShowDate)
    : [...state.shows];
  if (state.lastShowId) {
    const idx = list.findIndex((s) => s.id === state.lastShowId);
    if (idx > 0) list = [list[idx], ...list.slice(0, idx), ...list.slice(idx + 1)];
  }
  $("adminShowCount").textContent = `Hiển thị ${list.length} suất chiếu`;
  $("adminShowList").innerHTML = list.length ? list.map((s) => {
    const m = state.movies.get(s.movieId);
    const isNew = s.id === state.lastShowId;
    const endStr = calcEndTimeStr(s.startsAt, m ? m.minutes : 120);
    return `<div class="admin-item ${isNew ? "highlight" : ""}">
      <div>
        <b>${esc(m ? m.title : s.movieId)}</b> ${isNew ? `<span class="badge">Mới</span>` : ""} <span class="muted small">(${esc(s.id)})</span>
        <div class="muted small">${dayLabel(dateKey(s.startsAt))} • ${hhmm(s.startsAt)}–${endStr} • ${esc(s.room)} • ${s.rows}x${s.columns} ghế • Giá Thường ${money(s.price)}</div>
      </div>
      <div class="actions">
        <button type="button" class="btn" data-edit-show="${esc(s.id)}">Sửa</button>
        <button type="button" class="btn danger" data-del-show="${esc(s.id)}">Xóa suất</button>
      </div>
    </div>`;
  }).join("") : `<div class="panel empty">Không có suất chiếu nào${state.adminShowDate ? " trong ngày đã chọn" : ""}.</div>`;
  $("adminShowList").querySelectorAll("[data-edit-show]").forEach((btn) => btn.addEventListener("click", () => {
    const s = state.shows.find((x) => x.id === btn.dataset.editShow);
    if (!s) return;
    const f = $("addShowForm");
    f.showtimeId.value = s.id;
    f.movieId.value = s.movieId;
    f.room.value = s.room;
    f.startsAt.value = s.startsAt.slice(0, 16);
    f.rows.value = s.rows;
    f.columns.value = s.columns;
    updateShowEndPreview();
    $("showFormTitle").textContent = `Sửa suất chiếu (${s.id})`;
    $("showFormSubmit").textContent = "Lưu thay đổi";
    openModal("showModal");
  }));
  $("adminShowList").querySelectorAll("[data-del-show]").forEach((btn) => btn.addEventListener("click", async () => {
    if (!confirm(`Xóa suất chiếu ${btn.dataset.delShow}?`)) return;
    btn.disabled = true;
    try {
      await api("/api/admin/showtimes/delete", { showtimeId: btn.dataset.delShow });
      toast("Đã xóa suất chiếu.");
      await refreshAfterAdminChange();
    } catch (e) {
      toast(e.message, true);
      btn.disabled = false;
    }
  }));
}

async function loadAdminBookings() {
  const box = $("adminBookingList");
  box.innerHTML = `<div class="muted">Đang tải...</div>`;
  try {
    const list = await api("/api/admin/bookings");
    if (!list.length) { box.innerHTML = `<div class="panel empty">Chưa có đơn đặt vé nào.</div>`; return; }
    box.innerHTML = list.map((b) => {
      const show = state.shows.find((s) => s.id === b.showtimeId);
      const movie = show && state.movies.get(show.movieId);
      return `<div class="ticket ${b.cancelled ? "cancelled" : ""}">
        <div class="row" style="margin:0"><h3>${esc(movie ? movie.title : b.showtimeId)}</h3>
          <span class="badge ${b.cancelled ? "off" : ""}">${b.cancelled ? "Đã hủy" : "Hiệu lực"}</span></div>
        <div class="muted small">Khách: <b>${esc(b.username)}</b></div>
        <div class="muted">${show ? `${dayLabel(dateKey(show.startsAt))} • ${hhmm(show.startsAt)} • ${esc(show.room)}` : ""}</div>
        <div>Ghế: <b>${b.seats.map(esc).join(", ")}</b></div>
        <div class="muted small">Mã: ${esc(b.id)}</div>
        <div class="row"><b>${money(b.total)}</b>
          ${!b.cancelled ? `<button type="button" class="btn danger" data-admin-cancel="${esc(b.id)}">Hủy vé</button>` : ""}</div>
      </div>`;
    }).join("");
    box.querySelectorAll("[data-admin-cancel]").forEach((btn) => btn.addEventListener("click", async () => {
      if (!confirm(`Admin hủy vé ${btn.dataset.adminCancel}?`)) return;
      btn.disabled = true;
      try {
        await api("/api/admin/bookings/cancel", { bookingId: btn.dataset.adminCancel });
        toast("Đã hủy vé.");
        await loadAdmin();
      } catch (e) {
        toast(e.message, true);
        btn.disabled = false;
      }
    }));
  } catch (e) {
    box.innerHTML = `<div class="panel empty">${esc(e.message)}</div>`;
  }
}

async function refreshAfterAdminChange() {
  await loadAdmin();
  renderMovies();
  renderDetail();
}

function resetMovieForm() {
  const f = $("addMovieForm");
  f.reset();
  f.movieId.value = "";
  $("movieFormTitle").textContent = "Thêm phim mới";
  $("movieFormSubmit").textContent = "Thêm phim";
}

function resetShowForm() {
  const f = $("addShowForm");
  f.reset();
  f.showtimeId.value = "";
  $("showFormTitle").textContent = "Thêm suất chiếu mới";
  $("showFormSubmit").textContent = "Thêm suất chiếu";
  updateShowEndPreview();
}

async function loadPricing() {
  try {
    const p = await api("/api/admin/pricing");
    const f = $("pricingForm");
    f.basePrice.value = p.basePrice;
    f.vipSurcharge.value = p.vipSurcharge;
    f.coupleSurcharge.value = p.coupleSurcharge;
    f.weekendSurcharge.value = p.weekendSurcharge;
    f.holidaySurcharge.value = p.holidaySurcharge;
    f.earlyLateDiscount.value = p.earlyLateDiscount;
    f.holidays.value = (p.holidays || []).join(", ");
  } catch (e) {
    toast(e.message, true);
  }
}

$("addShowForm").movieId.addEventListener("change", updateShowEndPreview);
$("addShowForm").startsAt.addEventListener("input", updateShowEndPreview);

$("addRoomForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.target.querySelector("button[type=submit]");
  btn.disabled = true;
  try {
    const data = Object.fromEntries(new FormData(e.target));
    await api("/api/admin/rooms/add", data);
    closeModal("roomModal");
    toast(`Đã thêm ${data.room.trim()}.`);
    await refreshAfterAdminChange();
  } catch (err) {
    toast(err.message, true);
  } finally {
    btn.disabled = false;
  }
});

$("pricingForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.target.querySelector("button[type=submit]");
  btn.disabled = true;
  try {
    await api("/api/admin/pricing", Object.fromEntries(new FormData(e.target)));
    toast("Đã lưu bảng giá và cập nhật toàn bộ suất chiếu.");
    await refreshAfterAdminChange();
  } catch (err) {
    toast(err.message, true);
  } finally {
    btn.disabled = false;
  }
});

$("movieFormCancel").addEventListener("click", resetMovieForm);
$("showFormCancel").addEventListener("click", resetShowForm);

$("adminShowDateFilter").addEventListener("change", (e) => {
  state.adminShowDate = e.target.value || "";
  renderAdminShows();
});

$("adminShowDateClear").addEventListener("click", () => {
  state.adminShowDate = "";
  $("adminShowDateFilter").value = "";
  renderAdminShows();
});

$("addMovieForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = $("movieFormSubmit");
  btn.disabled = true;
  try {
    const data = Object.fromEntries(new FormData(e.target));
    const isEdit = Boolean(data.movieId);
    await api(isEdit ? "/api/admin/movies/update" : "/api/admin/movies/add", data);
    resetMovieForm();
    closeModal("movieModal");
    toast(isEdit ? "Đã cập nhật phim." : "Đã thêm phim mới.");
    await refreshAfterAdminChange();
  } catch (err) {
    toast(err.message, true);
  } finally {
    btn.disabled = false;
  }
});

$("addShowForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = $("showFormSubmit");
  btn.disabled = true;
  try {
    const data = Object.fromEntries(new FormData(e.target));
    const isEdit = Boolean(data.showtimeId);
    const saved = await api(isEdit ? "/api/admin/showtimes/update" : "/api/admin/showtimes/add", data);
    state.lastShowId = saved.id;
    if (state.adminShowDate && state.adminShowDate !== dateKey(saved.startsAt)) {
      state.adminShowDate = dateKey(saved.startsAt);
      $("adminShowDateFilter").value = state.adminShowDate;
    }
    resetShowForm();
    closeModal("showModal");
    toast(isEdit ? "Đã cập nhật suất chiếu." : "Đã thêm suất chiếu.");
    await refreshAfterAdminChange();
  } catch (err) {
    toast(err.message, true);
  } finally {
    btn.disabled = false;
  }
});

// ---------------- Khởi động ----------------
(async () => {
  try {
    state.me = await api("/api/me");
    await enterApp();
  } catch (e) {
    showAuth();
    if (e.code === "RMI_DOWN" || e.code === "HTTP_DOWN") $("authError").textContent = e.message;
  }
})();
