(function () {
  if (window.__martechStageAlignV7) return;
  window.__martechStageAlignV7 = true;

  // 恢复原生 Stage View：去掉旧版改布局 / 英译中脚本残留。
  ['martech-stage-align-v3', 'martech-stage-align-v4', 'martech-stage-align-v5', 'martech-stage-align-v6', 'martech-stage-align-v7'].forEach(function (id) {
    var el = document.getElementById(id);
    if (el) el.remove();
  });

  // 仅保留：阶段视图不要被短 max-height 裁成两三行。其它全部用 Jenkins 原生英文 UI。
  var style = document.createElement('style');
  style.id = 'martech-stage-align-v7';
  style.textContent =
    '#pipeline-box .table-box,.cbwf-stage-view .table-box{max-height:none!important;overflow:visible!important;}' +
    '#pipeline-box,.cbwf-stage-view{min-height:360px;}';
  (document.head || document.documentElement).appendChild(style);

  // 清掉旧脚本写在节点上的行内样式
  function resetOnce() {
    var root =
      document.querySelector('#pipeline-box') ||
      document.querySelector('.cbwf-stage-view') ||
      document.querySelector('.pipeline-stage-view');
    if (!root) return;
    root.querySelectorAll('.jobName, .caption, .build-caption, .stage-header, .stage-cell, [data-martech-hidden]').forEach(function (el) {
      el.removeAttribute('style');
      el.removeAttribute('data-martech-hidden');
    });
  }
  resetOnce();
  setTimeout(resetOnce, 500);
  setTimeout(resetOnce, 1500);
})();
