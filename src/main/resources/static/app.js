'use strict';
const $ = (selector) => document.querySelector(selector);
const escapeHtml = (value) => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const e = escapeHtml;
const roleName = {ADMIN:'Quản trị viên', TEACHER:'Giảng viên', STUDENT:'Sinh viên'};
let me, courses = [], subjects = [], currentCourse, currentTab = 'overview';
let cleanup = () => {}, formSubmit, confirmAction, toastTimer;
const time = value => value ? new Date(value).toLocaleString('vi-VN', {hour:'2-digit',minute:'2-digit',day:'2-digit',month:'2-digit',year:'numeric'}) : '—';
const actionButton = (action, id, label, css = '') => `<button class="${css}" data-action="${action}" data-id="${e(id)}">${label}</button>`;
const badge = (text, color = '') => `<span class="tag ${color}">${e(text)}</span>`;
const empty = (title, detail = '') => `<div class="empty"><strong>${e(title)}</strong>${e(detail)}</div>`;

function toast(message, error = false) {
  clearTimeout(toastTimer);
  $('#toast').textContent = message;
  $('#toast').className = error ? 'error' : '';
  $('#toast').hidden = false;
  toastTimer = setTimeout(() => $('#toast').hidden = true, 6500);
}

async function api(path, method = 'GET', body) {
  const headers = {'Accept':'application/json'};
  headers[$('meta[name=csrf-header]').content] = $('meta[name=csrf-token]').content;
  const options = {method, headers};
  if (body instanceof FormData) options.body = body;
  else if (body !== undefined) { headers['Content-Type'] = 'application/json'; options.body = JSON.stringify(body); }
  const response = await fetch('/api' + path, options);
  if (response.status === 401) { location.href = '/login'; throw new Error('Vui lòng đăng nhập lại.'); }
  if (!response.ok) {
    const error = await response.json().catch(() => ({}));
    throw new Error(error.message || 'Không thể thực hiện yêu cầu. Vui lòng thử lại.');
  }
  const text = await response.text();
  return text ? JSON.parse(text) : null;
}

function table(headers, rows) {
  return `<div class="table-wrap"><table><thead><tr>${headers.map(h => `<th>${e(h)}</th>`).join('')}</tr></thead><tbody>${rows.join('')}</tbody></table></div>`;
}
function page(title, subtitle, buttons = '') {
  return `<div class="page-heading"><div><span class="eyebrow">${me.role === 'STUDENT' ? 'HÀNH TRÌNH HỌC TẬP' : 'QUẢN LÝ GIẢNG DẠY'}</span><h1>${e(title)}</h1><p class="muted">${e(subtitle)}</p></div><div class="actions">${buttons}</div></div>`;
}
function activate(tab) {
  cleanup(); cleanup = () => {};
  currentTab = tab;
  document.querySelectorAll('nav a').forEach(a => a.classList.toggle('active', a.dataset.tab === tab));
}
function courseCards(list) {
  if (!list.length) return empty('Chưa có lớp học', me.role === 'STUDENT' ? 'Liên hệ giảng viên để được thêm vào lớp.' : 'Tạo lớp học đầu tiên và thêm danh sách sinh viên.');
  return `<div class="cards">${list.map(c => `<article class="course-card">${badge(c.code)}<div><h3>${e(c.name)}</h3><p class="muted">${e(c.subject_name)}</p></div><div class="course-meta"><span>${e(c.teacher_name)}</span><span>${c.student_count} sinh viên</span></div><div class="actions">${actionButton('course', c.id, 'Mở lớp học', 'primary')}${me.role !== 'STUDENT' ? actionButton('edit-course', c.id, 'Sửa') : ''}</div></article>`).join('')}</div>`;
}

async function overview() {
  activate('overview');
  const summary = await api('/summary');
  courses = await api('/courses');
  let third = me.role === 'STUDENT' ? (await api('/history')).length : courses.reduce((n,c) => n + Number(c.student_count), 0);
  $('#content').innerHTML = page(`Xin chào, ${me.fullName}`, 'Sẵn sàng cho một buổi học hiệu quả.', me.role === 'STUDENT' ? actionButton('scan', '', 'Quét mã điểm danh', 'primary') : actionButton('new-course', '', 'Tạo lớp học', 'primary'))
    + `<div class="stats"><div class="stat accent"><small>Lớp học của bạn</small><strong>${summary.courses}</strong></div><div class="stat"><small>Vai trò</small><strong style="font-size:22px">${roleName[me.role]}</strong></div><div class="stat"><small>${me.role === 'STUDENT' ? 'Lượt đã điểm danh' : 'Lượt ghi danh'}</small><strong>${third}</strong></div></div>`
    + `<div class="panel-heading"><h2>Lớp học đang theo dõi</h2><span class="muted">${courses.length} lớp</span></div>${courseCards(courses)}`
    + `<div class="notice section-gap">${me.role === 'STUDENT' ? 'Quét mã QR mới nhất trên màn hình giảng viên. Bạn có thể kiểm tra kết quả trong Lịch sử điểm danh.' : 'Mở một lớp để tạo buổi học, trình chiếu QR và theo dõi sinh viên đã điểm danh.'}</div>`;
}

async function showCourses() {
  activate('courses'); courses = await api('/courses');
  $('#content').innerHTML = page('Lớp học', 'Danh sách lớp và không gian điểm danh.', me.role !== 'STUDENT' ? actionButton('new-course', '', 'Tạo lớp học', 'primary') : '') + courseCards(courses);
}

function sessionStatus(s) {
  if (s.closed || new Date(s.ends_at) <= new Date()) return badge('Đã đóng');
  if (new Date(s.starts_at) > new Date()) return badge('Sắp diễn ra','orange');
  return badge('Đang mở','green');
}

async function showCourse(id) {
  activate('courses');
  courses = await api('/courses'); currentCourse = courses.find(c => c.id === Number(id));
  if (!currentCourse) throw new Error('Không tìm thấy lớp học.');
  const c = currentCourse;
  const [sessions, report] = await Promise.all([api(`/courses/${id}/sessions`), api(`/courses/${id}/report`)]);
  const manager = me.role !== 'STUDENT';
  $('#content').innerHTML = `<a class="back-link" href="#courses">‹ Danh sách lớp học</a>`
    + page(c.name, `${c.code} · ${c.subject_name} · ${c.teacher_name}`, manager ? actionButton('new-session', c.id, 'Tạo buổi điểm danh','primary') + actionButton('roster', c.id, 'Danh sách sinh viên') : actionButton('scan','','Quét QR','primary'))
    + `<section class="panel"><div class="panel-heading"><h2>Các buổi học</h2><span class="muted">${sessions.length} buổi</span></div>`
    + (sessions.length ? table(['Buổi học','Thời gian','Trạng thái', ...(manager ? ['Đã điểm danh','Thao tác'] : [])], sessions.map(s => `<tr><td><strong>${e(s.title)}</strong></td><td>${time(s.starts_at)}<small>Đến ${time(s.ends_at)}</small></td><td>${sessionStatus(s)}</td>${manager ? `<td>${s.attendance_count} / ${c.student_count}</td><td><div class="actions">${actionButton('present',s.id,'Mở màn hình QR')}${!s.closed && new Date(s.ends_at) > new Date() ? actionButton('close-session',s.id,'Đóng buổi','danger') : ''}</div></td>` : ''}</tr>`)) : empty('Chưa có buổi học', 'Các buổi điểm danh của lớp sẽ xuất hiện ở đây.'))
    + `</section><section class="panel"><div class="panel-heading"><h2>Thống kê chuyên cần</h2>${manager ? `<a class="link-button" href="/api/manage/courses/${c.id}/export">Xuất Excel</a>` : ''}</div><p class="help">Thống kê tính trên các buổi đã đóng hoặc đã kết thúc. Cảnh báo khi tỷ lệ vắng vượt 20%.</p>${reportTable(report)}</section>`;
}

function reportTable(rows) {
  return rows.length ? table(['Sinh viên','Tổng buổi','Có mặt','Vắng','Tỷ lệ vắng','Theo dõi'], rows.map(r => `<tr><td><strong>${e(r.full_name)}</strong><small>${e(r.username)}</small></td><td>${r.total}</td><td>${r.present}</td><td>${r.absent}</td><td>${r.absence_percent}%<div class="meter ${r.warning ? 'warn' : ''}"><span style="width:${Number(r.absence_percent)}%"></span></div></td><td>${r.warning ? badge('Vượt ngưỡng','orange') : badge(r.total ? 'Trong ngưỡng' : 'Chưa có số liệu', r.total ? 'green' : '')}</td></tr>`)) : empty('Chưa có dữ liệu chuyên cần');
}

async function reports() {
  activate('reports'); courses = await api('/courses');
  $('#content').innerHTML = page('Báo cáo chuyên cần', 'Theo dõi kết quả theo từng lớp học và môn học.')
    + `<div class="toolbar"><label class="screen-reader" for="report-course">Chọn lớp học</label><select id="report-course" style="max-width:400px">${courses.map(c=>`<option value="${c.id}">${e(c.code)} · ${e(c.name)}</option>`).join('')}</select></div><div id="report-body" class="panel"></div>`;
  const update = async () => { if (!courses.length) { $('#report-body').innerHTML = empty('Chưa có lớp học'); return; }
    const id = $('#report-course').value;
    const rows = await api(`/courses/${id}/report`);
    $('#report-body').innerHTML = `<div class="panel-heading"><h2>Kết quả chuyên cần</h2>${me.role !== 'STUDENT' ? `<a class="link-button" href="/api/manage/courses/${id}/export">Xuất Excel</a>` : ''}</div><p class="help">Chỉ tính các buổi đã đóng hoặc đã kết thúc. Cảnh báo khi vắng trên 20% số buổi.</p>` + reportTable(rows);
  };
  $('#report-course').addEventListener('change', () => update().catch(err=>toast(err.message,true)));
  await update();
}

async function showHistory() {
  activate('history'); const rows = await api('/history');
  $('#content').innerHTML = page('Lịch sử điểm danh', 'Các lượt điểm danh đã được ghi nhận cho tài khoản của bạn.')
    + `<div class="panel">${rows.length ? table(['Buổi học','Lớp học','Thời điểm ghi nhận','Kết quả'],rows.map(r=>`<tr><td>${e(r.title)}</td><td>${e(r.course_name)}<small>${e(r.course_code)}</small></td><td>${time(r.checked_at)}</td><td>${badge('Thành công','green')}</td></tr>`)) : empty('Chưa có lượt điểm danh', 'Quét mã QR trong buổi học để bắt đầu.')}</div>`;
}

function field(name, label, value = '', type = 'text', extra = '') {
  return `<label>${e(label)}<input name="${name}" type="${type}" value="${e(value)}" ${extra} required></label>`;
}
function select(name,label,options,value) {
  return `<label>${e(label)}<select name="${name}" required>${options.map(o=>`<option value="${e(o[0])}" ${String(o[0])===String(value) ? 'selected' : ''}>${e(o[1])}</option>`).join('')}</select></label>`;
}
function modal(title, html, submit) {
  $('#modal-title').textContent=title;
  $('#modal-body').innerHTML = `<form id="dialog-form">${html}<div id="form-error" class="notice error" hidden></div><div class="actions"><button class="primary" type="submit">Lưu thay đổi</button><button type="button" data-action="close-modal">Hủy</button></div></form>`;
  formSubmit = submit;
  if (!$('#modal').open) $('#modal').showModal();
}
function confirmModal(title, description, callback) {
  modal(title, `<p>${e(description)}</p>`, async()=>{await callback();});
  $('#dialog-form button[type=submit]').textContent='Xác nhận';
}

async function courseForm(id) {
  const [allSubjects, allCourses] = await Promise.all([api('/subjects'),api('/courses')]);
  const c = allCourses.find(c=>c.id===Number(id)) || {};
  const teachers = me.role==='ADMIN' ? (await api('/admin/users')).filter(u=>u.role==='TEACHER' && u.enabled).map(u=>[u.id,u.full_name]) : [[me.id,me.fullName]];
  if (!allSubjects.length || !teachers.length) throw new Error('Cần tạo môn học và tài khoản giảng viên trước.');
  modal(c.id ? 'Sửa lớp học' : 'Tạo lớp học', field('code','Mã lớp',c.code,'text','maxlength="40"')+field('name','Tên lớp',c.name,'text','maxlength="150"')
    +select('subjectId','Môn học',allSubjects.map(s=>[s.id,s.name]),c.subject_id)+select('teacherId','Giảng viên',teachers,c.teacher_id)
    +(c.id ? `<button type="button" class="danger" data-action="delete-course" data-id="${c.id}">Xóa lớp trống</button><p class="help">Lớp có dữ liệu liên quan sẽ được giữ lại.</p>` : ''),
    async data=>{await api('/manage/courses'+(c.id ? '/'+c.id : ''), c.id ? 'PUT':'POST', {...data,subjectId:Number(data.subjectId),teacherId:Number(data.teacherId)}); await showCourses();});
}

async function roster(id) {
  const [rows,students] = await Promise.all([api(`/manage/courses/${id}/roster`),api('/manage/students')]);
  $('#modal-title').textContent='Danh sách sinh viên';
  const available = students.filter(s=>!rows.some(r=>r.id===s.id));
  $('#modal-body').innerHTML=`<p class="help">Chốt danh sách trước khi buổi đầu tiên bắt đầu. Khi đó danh sách sẽ được khóa để giữ nhất quán thống kê.</p>`
    +(available.length ? `<form id="enrollment-form" data-course="${id}">${select('studentId','Thêm sinh viên',available.map(s=>[s.id,`${s.username} · ${s.full_name}`]))}<button class="primary" type="submit">Thêm vào lớp</button><div id="form-error" class="notice error" hidden></div></form>` : '')
    +`<div class="section-gap">${rows.length ? table(['Sinh viên',''],rows.map(r=>`<tr><td>${e(r.full_name)}<small>${e(r.username)}</small></td><td>${actionButton('unenroll',`${id}:${r.id}`,'Gỡ','danger')}</td></tr>`)):empty('Lớp chưa có sinh viên')}</div>`;
  if(!$('#modal').open) $('#modal').showModal();
}

function localInput(date) { const d = new Date(date); return new Date(d.getTime()-d.getTimezoneOffset()*60000).toISOString().slice(0,16); }
function sessionForm(id) {
  modal('Tạo buổi điểm danh',field('title','Tên buổi học','','text','maxlength="150"')+`<div class="form-grid">${field('startsAt','Bắt đầu',localInput(Date.now()),'datetime-local')}${field('endsAt','Kết thúc',localInput(Date.now()+90*60000),'datetime-local')}</div><p class="help">Giờ hiển thị theo múi giờ trên thiết bị của bạn.</p>`,
    async data=>{await api('/manage/sessions','POST',{courseId:Number(id),title:data.title,startsAt:new Date(data.startsAt).toISOString(),endsAt:new Date(data.endsAt).toISOString()});await showCourse(id);});
}

async function users() {
  activate('users'); const rows=await api('/admin/users');
  $('#content').innerHTML = page('Tài khoản', 'Quản lý quyền truy cập và danh tính trong hệ thống.',actionButton('new-user','','Tạo tài khoản','primary'))
    +`<div class="panel"><div class="toolbar"><label class="screen-reader" for="user-search">Tìm tài khoản</label><input id="user-search" class="search" placeholder="Tìm tên hoặc tài khoản…"></div><div id="users-table"></div></div>`;
  const draw=query=>{$('#users-table').innerHTML=table(['Họ tên','Tài khoản','Vai trò','Trạng thái','Thao tác'], rows.filter(u=>(u.full_name+' '+u.username).toLocaleLowerCase('vi').includes(query.toLocaleLowerCase('vi'))).map(u=>`<tr><td>${e(u.full_name)}</td><td>${e(u.username)}</td><td>${roleName[u.role]}</td><td>${badge(u.enabled ? 'Hoạt động':'Đã khóa',u.enabled?'green':'')}</td><td><div class="actions">${actionButton('edit-user',u.id,'Sửa')}${actionButton('reset-password',u.id,'Đặt mật khẩu')}</div></td></tr>`));};
  draw('');$('#user-search').addEventListener('input',event=>draw(event.target.value));
}
async function userForm(id) {
  const u = id ? (await api('/admin/users')).find(u=>u.id===Number(id)) : null;
  if(u) {
    modal('Sửa tài khoản',field('fullName','Họ và tên',u.full_name,'text','maxlength="150"')+select('enabled','Trạng thái', [['true','Hoạt động'],['false','Khóa tài khoản']],String(u.enabled))
      +`<button class="danger" type="button" data-action="delete-user" data-id="${u.id}">Xóa tài khoản chưa có dữ liệu</button>`,
      async data=>{await api(`/admin/users/${u.id}`,'PUT',{fullName:data.fullName,enabled:data.enabled==='true'});await users();});
  } else modal('Tạo tài khoản',field('username','Tên đăng nhập','','text','pattern="[A-Za-z0-9._-]{3,80}" maxlength="80" autocomplete="off"')+field('fullName','Họ và tên','','text','maxlength="150"')+field('password','Mật khẩu (10–72 ký tự)','','password','minlength="10" maxlength="72" autocomplete="new-password"')+select('role','Vai trò',Object.entries(roleName).map(([key,value])=>[key,value]),'STUDENT'),async data=>{await api('/admin/users','POST',data);await users();});
}
async function showSubjects() {
  activate('subjects'); subjects=await api('/subjects');
  $('#content').innerHTML=page('Môn học','Danh mục môn dùng để tổ chức các lớp học.',actionButton('new-subject','','Thêm môn học','primary'))+`<div class="panel">${subjects.length ? table(['Mã môn','Tên môn','Thao tác'],subjects.map(s=>`<tr><td>${e(s.code)}</td><td>${e(s.name)}</td><td><div class="actions">${actionButton('edit-subject',s.id,'Sửa')}${actionButton('delete-subject',s.id,'Xóa','danger')}</div></td></tr>`)):empty('Chưa có môn học')}</div>`;
}
function subjectForm(id) {
  const s=subjects.find(s=>s.id===Number(id))||{};
  modal(s.id?'Sửa môn học':'Thêm môn học',field('code','Mã môn',s.code,'text','maxlength="30"')+field('name','Tên môn',s.name,'text','maxlength="150"'),async data=>{await api('/admin/subjects'+(s.id?'/'+s.id:''),s.id?'PUT':'POST',data);await showSubjects();});
}

async function present(id) {
  activate('courses'); const session=await api(`/manage/sessions/${id}`);
  $('#content').innerHTML=`<a href="#course/${session.course_id}" class="back-link">‹ Quay lại lớp học</a>`+page(session.title,`${session.course_code} · ${session.course_name}`,actionButton('fullscreen','','Toàn màn hình'))
    +`<div class="present-layout"><section class="qr-stage"><span class="eyebrow">QUÉT MÃ ĐỂ ĐIỂM DANH</span><div id="qr-image" class="qr-placeholder">Đang lấy mã QR…</div><div id="qr-status" class="countdown"></div><p class="help">Sinh viên đăng nhập bằng điện thoại và quét mã hiện tại.</p></section><section class="panel"><span class="eyebrow">HIỆN DIỆN TRONG LỚP</span><div><span class="big-count" id="live-count">0</span><span class="muted"> sinh viên đã điểm danh</span></div><p class="help">Cập nhật trực tiếp · Kết thúc ${time(session.ends_at)}</p><div id="live-list"></div><div class="section-gap">${actionButton('close-session',id,'Đóng buổi điểm danh','danger')}</div></section></div>`;
  let expires=0,offset=0,stopped=false,busy=false;
  const refresh=async()=>{
    if(stopped||busy)return; busy=true;
    try {const qr=await api(`/manage/sessions/${id}/qr`);if(stopped)return;
      expires=qr.expiresAt;offset=qr.serverTime-Date.now()/1000;
      $('#qr-image').className='';$('#qr-image').innerHTML=`<img src="${e(qr.image)}" alt="Mã QR điểm danh buổi học">`;
    }catch(err){if(!stopped){$('#qr-image').className='qr-placeholder';$('#qr-image').textContent=err.message;expires=0;}}
    finally{busy=false;}
  };
  const updateRows=rows=>{if(stopped)return;$('#live-count').textContent=rows.length;$('#live-list').innerHTML=rows.length ? table(['Sinh viên','Thời điểm'],rows.slice(-12).reverse().map(r=>`<tr><td>${e(r.full_name)}<small>${e(r.username)}</small></td><td>${time(r.checked_at)}</td></tr>`)):empty('Đang chờ sinh viên quét mã');};
  updateRows(await api(`/manage/sessions/${id}/attendance`));await refresh();
  const events=new EventSource(`/api/manage/sessions/${id}/events`);
  events.addEventListener('attendance',event=>updateRows(JSON.parse(event.data)));
  const timer=setInterval(()=>{if(stopped)return;const left=Math.max(0,Math.ceil(expires-Date.now()/1000-offset));$('#qr-status').textContent=expires ? `Mã tự đổi sau ${left} giây` : 'Buổi chưa mở hoặc đã kết thúc';if(expires&&left===0){$('#qr-image').textContent='Đang làm mới mã…';expires=0;refresh();}},250);
  const poll=setInterval(refresh,5000);
  cleanup=()=>{stopped=true;clearInterval(timer);clearInterval(poll);events.close();};
}

async function scan() {
  activate('scan');
  const query = new URLSearchParams(location.search);
  if(query.has('token')) { sessionStorage.setItem('pendingQr',query.get('token'));historyReplace(); }
  const pending=sessionStorage.getItem('pendingQr')||'';
  $('#content').innerHTML=`<div class="scanner">${page('Điểm danh bằng QR','Quét mã đang hiển thị trên màn hình giảng viên.')}<section class="panel"><div id="scan-result"></div><form id="checkin-form"><label>Mã QR hoặc liên kết điểm danh<input name="token" id="scan-token" value="${e(pending)}" required maxlength="2000" placeholder="Quét bằng camera hoặc dán liên kết"></label><button class="primary wide" type="submit">Xác nhận điểm danh</button></form><div class="camera-box"><video id="camera" playsinline muted hidden></video><canvas id="camera-canvas"></canvas><div class="actions">${actionButton('camera','','Bật camera')}${actionButton('stop-camera','','Dừng camera')}<label class="link-button" style="margin:0;cursor:pointer">Chọn ảnh QR<input id="qr-file" type="file" accept="image/png,image/jpeg" style="display:none"></label></div><p class="help">Camera cần HTTPS hoặc localhost. Bạn cũng có thể dùng camera điện thoại để mở trực tiếp liên kết trong QR.</p></div></section></div>`;
  let stream,timer,stopped=false,decoding=false;
  const stop=()=>{if(timer)clearInterval(timer);if(stream)stream.getTracks().forEach(t=>t.stop());$('#camera')?.setAttribute('hidden','');};
  cleanup=()=>{stopped=true;stop();};
  window.startCamera=async()=>{
    stop();
    if(!navigator.mediaDevices?.getUserMedia)throw new Error('Camera cần HTTPS hoặc localhost. Hãy chọn ảnh QR hoặc mở liên kết bằng camera điện thoại.');
    stream=await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:'environment'},width:{ideal:960}},audio:false});
    if(stopped){stop();return;}
    const video=$('#camera');video.srcObject=stream;video.hidden=false;await video.play();
    timer=setInterval(async()=>{
      if(decoding||stopped||!video.videoWidth)return;decoding=true;
      try{const canvas=$('#camera-canvas');canvas.width=800;canvas.height=Math.round(video.videoHeight*800/video.videoWidth);canvas.getContext('2d').drawImage(video,0,0,canvas.width,canvas.height);
        const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',.8));const data=new FormData();data.append('image',blob,'frame.jpg');
        const result=await api('/qr/decode','POST',data);if(!stopped){$('#scan-token').value=result.token;stop();toast('Đã đọc mã QR. Nhấn Xác nhận điểm danh.');}
      }catch(err){/* A frame without a QR is expected while positioning the camera. */}finally{decoding=false;}
    },1100);
  };
  window.stopCamera=stop;
  $('#qr-file').addEventListener('change',async event=>{try{const file=event.target.files[0];if(!file)return;if(file.size>2*1024*1024)throw new Error('Ảnh tối đa 2 MB.');const data=new FormData();data.append('image',file);const result=await api('/qr/decode','POST',data);if(!stopped){$('#scan-token').value=result.token;toast('Đã đọc mã QR.');}}catch(err){toast(err.message,true);}});
}
function historyReplace(){window.history.replaceState({},'', '/scan#scan');}

async function navigate() {
  const route=location.hash.slice(1)|| (location.pathname==='/scan'?'scan':location.pathname.startsWith('/present/') ? 'present/'+location.pathname.split('/').pop() : 'overview');
  try{
    if(route.startsWith('course/'))await showCourse(route.split('/')[1]);
    else if(route.startsWith('present/'))await present(route.split('/')[1]);
    else await ({overview,courses:showCourses,reports,history:showHistory,users,subjects:showSubjects,scan}[route]||overview)();
  }catch(err){toast(err.message,true);}
}

document.addEventListener('click',async event=>{
  const button=event.target.closest('[data-action]');if(!button)return;
  const id=button.dataset.id;
  try{
    switch(button.dataset.action){
      case 'close-modal':$('#modal').close();break;
      case 'course':location.hash='course/'+id;break;
      case 'scan':location.hash='scan';break;
      case 'present':location.hash='present/'+id;break;
      case 'new-course':await courseForm();break;
      case 'edit-course':await courseForm(id);break;
      case 'delete-course':confirmModal('Xóa lớp học','Xác nhận xóa lớp này? Lớp có sinh viên hoặc buổi học sẽ không thể xóa.',async()=>{await api('/manage/courses/'+id,'DELETE');await showCourses();});break;
      case 'roster':await roster(id);break;
      case 'unenroll':{const [course,student]=id.split(':');await api(`/manage/courses/${course}/enrollments/${student}`,'DELETE');await roster(course);break;}
      case 'new-session':sessionForm(id);break;
      case 'close-session':confirmModal('Đóng buổi điểm danh','Sau khi đóng, sinh viên sẽ không thể gửi thêm lượt điểm danh. Tiếp tục?',async()=>{await api(`/manage/sessions/${id}/close`,'POST');if(location.hash.includes('present'))await present(id);else await showCourse(currentCourse.id);});break;
      case 'new-user':await userForm();break;
      case 'edit-user':await userForm(id);break;
      case 'delete-user':confirmModal('Xóa tài khoản','Tài khoản đã gắn với lớp hoặc lượt điểm danh sẽ không thể xóa.',async()=>{await api('/admin/users/'+id,'DELETE');await users();});break;
      case 'reset-password':modal('Đặt lại mật khẩu',field('password','Mật khẩu mới (10–72 ký tự)','','password','minlength="10" maxlength="72" autocomplete="new-password"'),async data=>api(`/admin/users/${id}/password`,'POST',data));break;
      case 'password':modal('Đổi mật khẩu',field('currentPassword','Mật khẩu hiện tại','','password','autocomplete="current-password"')+field('newPassword','Mật khẩu mới (10–72 ký tự)','','password','minlength="10" maxlength="72" autocomplete="new-password"'),async data=>api('/password','POST',data));break;
      case 'new-subject':subjectForm();break;
      case 'edit-subject':subjectForm(id);break;
      case 'delete-subject':confirmModal('Xóa môn học','Xác nhận xóa môn này? Môn đã có lớp sẽ không thể xóa.',async()=>{await api('/admin/subjects/'+id,'DELETE');await showSubjects();});break;
      case 'fullscreen':if(!document.fullscreenElement)await document.documentElement.requestFullscreen();else await document.exitFullscreen();break;
      case 'camera':await window.startCamera();break;
      case 'stop-camera':window.stopCamera();break;
    }
  }catch(err){toast(err.message,true);}
});

document.addEventListener('submit',async event=>{
  const form=event.target;
  if(!['dialog-form','enrollment-form','checkin-form'].includes(form.id))return;
  event.preventDefault();const button=form.querySelector('button[type=submit]');button.disabled=true;
  try{
    const data=Object.fromEntries(new FormData(form));
    if(form.id==='dialog-form'){await formSubmit(data);$('#modal').close();toast('Đã lưu thay đổi.');}
    if(form.id==='enrollment-form'){await api(`/manage/courses/${form.dataset.course}/enrollments`,'POST',{studentId:Number(data.studentId)});await roster(form.dataset.course);toast('Đã thêm sinh viên.');}
    if(form.id==='checkin-form'){const result=await api('/check-in','POST',data);sessionStorage.removeItem('pendingQr');$('#scan-result').innerHTML=`<div class="notice success"><strong>Điểm danh thành công</strong><br>${e(result.title)}<br>${time(result.checkedAt)}</div>`;$('#scan-token').value='';window.stopCamera?.();toast('Điểm danh thành công.');}
  }catch(err){const target=form.querySelector('#form-error');if(target){target.textContent=err.message;target.hidden=false;}else toast(err.message,true);}
  finally{button.disabled=false;}
});

async function start() {
  try{
    me=await api('/me');$('#identity').innerHTML=`<strong>${e(me.fullName)}</strong> <small> / ${roleName[me.role]}</small>`;
    const links=[['overview','Tổng quan'],['courses','Lớp học'],['reports','Chuyên cần']];
    if(me.role==='STUDENT')links.push(['scan','Quét mã QR'],['history','Lịch sử điểm danh']);
    if(me.role==='ADMIN')links.push(['users','Tài khoản'],['subjects','Môn học']);
    $('#navigation').innerHTML=links.map(([tab,name])=>`<a href="#${tab}" data-tab="${tab}">${name}</a>`).join('');
    if(location.pathname==='/scan'&&me.role!=='STUDENT'){toast('Hãy đăng nhập bằng tài khoản sinh viên để điểm danh.',true);window.history.replaceState({},'','/#overview');}
    window.addEventListener('hashchange',navigate);window.addEventListener('beforeunload',()=>cleanup());await navigate();
  }catch(err){$('#content').innerHTML=empty('Chưa thể tải ứng dụng',err.message);}
}
start();
