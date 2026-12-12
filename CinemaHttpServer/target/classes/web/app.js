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
  me: null, movies: new Map(), shows: [], date: null, movieId: null, showId: null,
  seatMap: null, selected: new Set(), requestId: null, timer: null, busy: false,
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
async function enterApp() {
  $("auth").classList.add("hidden");
  $("app").classList.remove("hidden");
  $("userName").textContent = state.me.displayName;
  const data = await api("/api/catalog");
  state.movies = new Map(data.movies.map((m) => [m.id, m]));
  state.shows = data.showtimes;
  // Chỉ liệt kê những ngày còn ít nhất một suất đang mở bán (bỏ ngày đã qua / hết suất).
  const dates = [...new Set(state.shows.filter((s) => !isClosed(s)).map((s) => dateKey(s.startsAt)))].sort();
  $("dateSelect").innerHTML = dates.length
    ? dates.map((d) => `<option value="${d}">${dayLabel(d)}</option>`).join("")
    : `<option value="">Chưa có lịch chiếu</option>`;
  state.date = dates[0] || null;
  state.movieId = state.showId = null;
  switchView("booking");
  renderMovies();
  renderDetail();
  synced(true);
  startPolling();
}

document.querySelectorAll(".btn.nav").forEach((b) => b.addEventListener("click", () => switchView(b.dataset.view)));

function switchView(view) {
  document.querySelectorAll(".btn.nav").forEach((b) => b.classList.toggle("active", b.dataset.view === view));
  $("bookingView").classList.toggle("hidden", view !== "booking");
  $("ticketsView").classList.toggle("hidden", view !== "tickets");
  if (view === "tickets") loadTickets();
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

function renderSeats() {
  const map = state.seatMap;
  const show = map.showtime;
  const grid = $("seatGrid");
  grid.style.gridTemplateColumns = `repeat(${show.columns}, 1fr)`;
  let html = "";
  for (let r = 0; r < show.rows; r++)
    for (let c = 1; c <= show.columns; c++) {
      const seat = String.fromCharCode(65 + r) + c;
      const taken = map.booked.includes(seat);
      html += `<button type="button" class="seat ${state.selected.has(seat) ? "sel" : ""}" data-seat="${seat}" ${taken ? "disabled" : ""}>${seat}</button>`;
    }
  grid.innerHTML = html;
  grid.querySelectorAll(".seat").forEach((b) => b.addEventListener("click", () => toggleSeat(b.dataset.seat)));
  $("showInfo").textContent = `${ddmm(show.startsAt)} • ${hhmm(show.startsAt)}  /  ${show.room}  /  ${money(show.price)} mỗi ghế`;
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
  const price = state.seatMap ? state.seatMap.showtime.price : 0;
  $("sumSeats").textContent = "Ghế: " + (seats.length ? seats.join(", ") : "—");
  $("sumTotal").textContent = money(price * seats.length);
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
