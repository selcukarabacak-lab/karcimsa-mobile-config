(function(){
 const q=s=>document.querySelector(s), root=document.documentElement;
 const live=q('header.topbar .live-badge'), counter=q('#alertCount');
 const ready=live && counter && q('header.topbar #alertCenterButton') && q('#alertCenter') &&
   q('header.topbar #kc66.kcMerged #kcProfile a[href="/hesap"]') && q('#kcProfile #kcExit');
 if(!ready){root.classList.remove('kcAndroidNav');return null}
 if(!q('#kcAndroidStyle')){
  const style=document.createElement('style');style.id='kcAndroidStyle';
  style.textContent=`
   html.kcAndroidNav body header.topbar.kcUnified #kc66.kcMerged,
   html.kcAndroidNav body header.topbar #alertCenterButton,
   html.kcAndroidNav body header.topbar .live-badge{display:none!important}
   html.kcAndroidNav body header.topbar.kcUnified .topbar-actions{display:flex!important;align-items:center;flex-wrap:wrap!important;min-width:0;max-width:100%;box-sizing:border-box;gap:8px!important}
   html.kcAndroidNav body header.topbar.kcUnified .topbar-actions>.sales-launch-area{flex:0 1 265px!important;min-width:0!important;max-width:100%!important;width:auto!important}
   html.kcAndroidNav body header.topbar.kcUnified .sales-launch-area .sales-launch-btn{display:flex!important;justify-content:center;align-items:center;width:100%!important;max-width:100%!important;min-width:0!important;min-height:44px!important;height:auto!important;padding:7px 10px!important;gap:8px!important;box-sizing:border-box;white-space:normal!important}
   html.kcAndroidNav body header.topbar.kcUnified .sales-launch-btn .sales-launch-text{min-width:0;white-space:normal!important}
   html.kcAndroidNav body header.topbar.kcUnified .sales-launch-btn .sales-launch-text strong{font-size:13px!important;line-height:1.25!important;white-space:normal!important;overflow-wrap:anywhere}
   @media(max-width:700px){
    html.kcAndroidNav body header.topbar.kcUnified .topbar-actions{grid-column:1/-1!important;width:100%!important}
    html.kcAndroidNav body header.topbar.kcUnified .topbar-actions>.sales-launch-area{flex:1 1 210px!important}
   }
  `;document.head.appendChild(style)
 }
 root.classList.add('kcAndroidNav');
 const admin=q('#kcProfile a.admin[href="/yonetim"]'), name=q('#kcProfile .kcName');
 return {status:live.textContent.trim(),count:counter.textContent.trim(),admin:!!admin&&!admin.hidden,name:name?name.textContent.trim():''}
})()