(function () {
  if (!/\/manage\/?$/.test(location.pathname)) return;

  var mapExact = {
    'System Configuration': '系统配置',
    'Security': '安全',
    'Status Information': '状态信息',
    'Tools and Actions': '工具和操作',
    'Troubleshooting': '故障排查',
    'Other': '其他',
    'Plugins': '插件',
    'Uncategorized': '未分类',
    'Clouds': '云',
    'Appearance': '外观',
    'Credentials': '凭据',
    'Credential Providers': '凭据提供者',
    'Role Management': '角色管理',
    'In-process Script Approval': '进程内脚本审批',
    'Configure the look and feel of Jenkins': '配置 Jenkins 的外观与风格。',
    'Configure the look and feel of Jenkins.': '配置 Jenkins 的外观与风格。',
    'Add, remove, and configure cloud instances to provision agents on-demand.': '添加、删除并配置云实例，按需提供代理节点。',
    'Secure Jenkins; define who is allowed to access/use the system.': '保护 Jenkins；定义谁可以访问/使用系统。',
    'Configure the credential providers and types': '配置凭据提供者与类型',
    'Configure credentials': '配置凭据',
    'Configure credentials ': '配置凭据',
    'Handle permissions by creating roles and assigning them to users/groups': '通过创建角色并分配给用户/组来管理权限',
    'Allows a Jenkins administrator to review proposed scripts (written e.g. in Groovy) which run inside the Jenkins process and so could bypass security restrictions.':
      '允许 Jenkins 管理员审查拟在 Jenkins 进程内运行的脚本（例如 Groovy），此类脚本可能绕过安全限制。'
  };

  function rewritePending(s) {
    return s
      .replace(/(\d+)\s+scripts?\s+pending\s+approval\.?/gi, '$1 个脚本待审批。')
      .replace(/(\d+)\s+signatures?\s+pending\s+approval\.?/gi, '$1 个签名待审批。')
      .replace(/(\d+)\s+classpath\s+entries?\s+pending\s+approval\.?/gi, '$1 个类路径条目待审批。')
      .replace(/(\d+)\s+dangerous\s+signatures?/gi, '$1 个危险签名')
      .replace(/previously\s+approved\s+which\s+ought\s+not\s+have\s+been\.?/gi, '此前已批准但本不应批准。')
      .replace(/approved\s+dangerous\s+signatures?/gi, '已批准的危险签名');
  }

  function rewriteTextNode(node) {
    var raw = node.nodeValue;
    if (!raw || !/\S/.test(raw)) return;
    var trimmed = raw.trim();
    if (mapExact[trimmed]) {
      node.nodeValue = raw.replace(trimmed, mapExact[trimmed]);
      return;
    }
    var n = rewritePending(raw);
    if (n !== raw) node.nodeValue = n;
  }

  function rewriteElementText(el) {
    if (!el) return;
    // Prefer rewriting own text nodes; for leaf-like titles use textContent
    if (el.children.length === 0) {
      var t = (el.textContent || '').trim();
      if (mapExact[t]) {
        el.textContent = mapExact[t];
        return;
      }
      var n = rewritePending(el.textContent || '');
      if (n !== el.textContent) el.textContent = n;
      return;
    }
    for (var i = 0; i < el.childNodes.length; i++) {
      var c = el.childNodes[i];
      if (c.nodeType === 3) rewriteTextNode(c);
      else if (c.nodeType === 1 && c.tagName !== 'SCRIPT' && c.tagName !== 'STYLE') rewriteElementText(c);
    }
  }

  function markScriptApproval() {
    var nodes = document.querySelectorAll('a, div, section, article');
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      var href = el.getAttribute && (el.getAttribute('href') || '');
      var text = el.textContent || '';
      var hit = (href && href.indexOf('scriptApproval') >= 0) ||
        text.indexOf('进程内脚本审批') >= 0 ||
        text.indexOf('In-process Script Approval') >= 0;
      if (!hit) continue;
      // climb to card-ish container
      var card = el.closest ? (el.closest('.jenkins-management-apps__item, .jenkins-management-link, a.jenkins-button, a') || el) : el;
      card.style.outline = '2px solid #d32f2f';
      card.style.outlineOffset = '4px';
      card.style.background = 'rgba(211,47,47,0.10)';
      card.style.borderRadius = '8px';
      var titles = card.querySelectorAll('dt, h2, h3, .jenkins-management-apps__title, .jenkins-management-link__title, .jenkins-!-font-bold');
      titles.forEach(function (t) {
        if (/进程内脚本审批|In-process Script Approval/.test(t.textContent || '')) {
          t.style.color = '#d32f2f';
          t.style.fontWeight = '700';
        }
      });
      var fonts = card.querySelectorAll('font[color="red"], font[color=\'red\']');
      fonts.forEach(function (f) {
        f.style.color = '#d32f2f';
        f.style.fontWeight = '700';
      });
    }
  }

  function run() {
    var root = document.getElementById('main-panel') || document.body;
    rewriteElementText(root);
    markScriptApproval();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', run);
  else run();
  // Jenkins may hydrate late
  setTimeout(run, 300);
  setTimeout(run, 1200);
})();
