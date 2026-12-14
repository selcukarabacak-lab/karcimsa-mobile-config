// Android-only shortcuts. Keep the portal's own permission check and open handler.
(function () {
  const reports = document.querySelector('a.reports-nav-link[href="raporlar.html"]');
  const entry = document.getElementById('productionEntryButton');
  const overlay = document.getElementById('productionEntryOverlay');
  if (!reports || !entry || !overlay || !window.kc66Session ||
      !window.kc66Session.production || document.getElementById('kcQuickMenu') ||
      entry.disabled || !window.HTMLDialogElement || !HTMLDialogElement.prototype.showModal) return;

  const style = document.createElement('style');
  style.textContent = `
    #kcQuickButton {cursor:pointer;background:linear-gradient(140deg,#126b91,#07526b);
      color:#f4ffff;border-color:#32d7c5;font-family:inherit;box-sizing:border-box}
    #kcQuickButton svg {width:21px;height:21px;transition:transform .22s ease}
    #kcQuickButton[aria-expanded=true] svg {transform:rotate(90deg)}
    #kcQuickMenu {position:fixed;box-sizing:border-box;inset:auto;margin:0;
      width:min(292px,calc(100vw - 24px));max-width:calc(100vw - 24px);
      max-height:calc(100vh - 24px);overflow:auto;overscroll-behavior:contain;
      background:#0c1e30;color:#f1f8ff;border:1px solid #30506c;
      padding:12px;border-radius:21px;box-shadow:0 18px 50px #020a17a6;
      font:14px/1.35 system-ui,sans-serif;text-align:left}
    #kcQuickMenu:not([open]) {display:none}
    #kcQuickMenu::backdrop {background:rgba(1,10,20,.55)}
    #kcQuickMenu .kcHead {display:flex;align-items:center;justify-content:space-between;
      padding-left:8px;color:#a8c2d9;font-size:11px;font-weight:750;letter-spacing:1.6px}
    #kcQuickMenu button,#kcQuickMenu a {box-sizing:border-box;cursor:pointer;
      display:flex;align-items:center;gap:12px;color:inherit;text-align:left;
      font:inherit;text-decoration:none;min-height:60px;width:100%;padding:10px;
      background:#142e46;border:1px solid #294963;border-radius:14px;margin-top:8px}
    #kcQuickMenu .kcClose {margin:0;min-height:40px;width:40px;height:40px;
      font-size:24px;justify-content:center;background:transparent;border:0}
    #kcQuickMenu .kcItem:active {background:#254967;transform:scale(.98)}
    #kcQuickMenu svg {display:block;width:38px;height:38px;flex:none;
      padding:8px;box-sizing:border-box;border-radius:11px;stroke-width:1.8;
      fill:none;stroke:currentColor;stroke-linecap:round;stroke-linejoin:round;
      background:#133f65;color:#76ccff}
    #kcQuickMenu .kcEntry svg {background:#0d484b;color:#55ebd2}
    #kcQuickMenu small {display:block;margin-top:3px;color:#aec8dd;font-size:11px}
    #kcQuickMenu .kcItem:after {content:'›';margin-left:auto;color:#9abbd5;font-size:22px}
    #kcQuickMenu :focus-visible,#kcQuickButton:focus-visible {outline:2px solid #62ebdb;outline-offset:1px}
    @keyframes kcMenuIn {from{opacity:0;transform:scale(.88) translateY(var(--shift))}to{opacity:1;transform:none}}
    @keyframes kcItemIn {from{opacity:0;transform:translateX(10px)}to{opacity:1;transform:none}}
    @media (prefers-reduced-motion:no-preference) {
      #kcQuickMenu[open] {animation:kcMenuIn .22s cubic-bezier(.17,.87,.32,1.12)}
      #kcQuickMenu[open] .kcItem {animation:kcItemIn .18s ease .05s backwards}
      #kcQuickMenu[open] .kcEntry {animation-delay:.09s}
    }
    @media (prefers-reduced-motion:reduce){#kcQuickButton svg{transition:none}}
  `;
  const trigger = document.createElement('button');
  trigger.type = 'button';
  trigger.className = 'reports-nav-link';
  trigger.id = 'kcQuickButton';
  trigger.setAttribute('aria-label','Hızlı menü: Raporlar ve Üretim Girişi');
  trigger.setAttribute('aria-expanded','false');
  trigger.setAttribute('aria-haspopup','dialog');
  trigger.setAttribute('aria-controls','kcQuickMenu');
  trigger.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true">
    <rect x="3" y="3" width="7" height="7" rx="2"/><rect x="14" y="3" width="7" height="7" rx="2"/>
    <rect x="3" y="14" width="7" height="7" rx="2"/><path d="M17.5 14v7M14 17.5h7"/></svg><span>MENÜ</span>`;
  const menu = document.createElement('dialog');
  menu.id = 'kcQuickMenu';
  menu.setAttribute('aria-labelledby','kcQuickTitle');
  menu.innerHTML = `
    <div class="kcHead"><b id="kcQuickTitle">HIZLI MENÜ</b>
      <button type="button" class="kcClose" aria-label="Menüyü kapat">×</button></div>
    <a class="kcItem" href="raporlar.html">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 20h18M6 16V9m6 7V4m6 12v-5"/></svg>
      <div><b>Raporlar</b><small>Satış, stok ve analizler</small></div></a>
    <button type="button" class="kcItem kcEntry">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 20V9l6 4V9l6 4V4h5l1 16zM7 17h1m3 0h1m3 0h1"/></svg>
      <div><b>Üretim Girişi</b><small>Üretim, nem ve duruşlar</small></div></button>`;
  function place() {
    if (!menu.open) return;
    const r = trigger.getBoundingClientRect();
    const above = r.top > innerHeight - r.bottom;
    const x = Math.max(12, Math.min(innerWidth - menu.offsetWidth - 12,r.right - menu.offsetWidth));
    const y = Math.max(12, Math.min(innerHeight - menu.offsetHeight - 12,
        above ? r.top-menu.offsetHeight-8 : r.bottom+8));
    menu.style.left = x+'px';
    menu.style.top = y+'px';
    menu.style.transformOrigin = above ? 'right bottom' : 'right top';
    menu.style.setProperty('--shift',above ? '10px' : '-10px');
  }
  const close = () => {if (menu.open) menu.close()};
  menu.addEventListener('close',()=>trigger.setAttribute('aria-expanded','false'));
  menu.addEventListener('click',e=>{
    const r=menu.getBoundingClientRect();
    if(e.target===menu && (e.clientX<r.left || e.clientX>r.right ||
       e.clientY<r.top || e.clientY>r.bottom)) close();
  });
  menu.querySelector('.kcClose').onclick = close;
  menu.querySelector('a').onclick = close;
  menu.querySelector('.kcEntry').onclick = () => {
    close();
    if(window.kc66Session && window.kc66Session.production && entry.isConnected && !entry.disabled) entry.click();
  };
  const originalStyle=entry.getAttribute('style');
  trigger.onclick = () => {
    if (menu.open) return;
    try {
      menu.showModal();
      place();
      trigger.setAttribute('aria-expanded','true');
    } catch (_) {
      close();
      trigger.replaceWith(reports);
      if (originalStyle===null) entry.removeAttribute('style'); else entry.setAttribute('style',originalStyle);
      menu.remove();
      style.remove();
      window.removeEventListener('resize',place);
      window.removeEventListener('pagehide',close);
    }
  };
  document.head.appendChild(style);
  document.body.appendChild(menu);
  window.addEventListener('resize',place);
  window.addEventListener('pagehide',close);
  reports.replaceWith(trigger);
  entry.style.setProperty('display','none','important');
})();
