package martech.ops;

import hudson.Extension;
import hudson.model.RootAction;
import java.io.IOException;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * Serves Stage View align loader + Logs redirect JS at /martech-ops/script.
 * Align logic lives in /userContent/martech-stage-align.js (hot-updatable).
 */
@Extension
public class OpsPageScripts implements RootAction {
    static final String JS =
            // Load V4 align from userContent (no plugin rebuild needed for CSS tweaks).
            "(function(){if(window.__martechStageAlignLoaderV4)return;window.__martechStageAlignLoaderV4=true;"
                    + "var u=document.createElement('script');"
                    + "u.src=(window.rootURL||'')+'/userContent/martech-stage-align.js?v=7';"
                    + "u.async=false;(document.head||document.documentElement).appendChild(u);})();"
                    // 任务侧栏只留：状态 / 发布 / 运维 / 配置文件（普通用户和管理员一样）
                    + "(function(){if(window.__martechSideNavTrimV1)return;window.__martechSideNavTrimV1=true;"
                    + "var keep={'\u72b6\u6001':1,'\u53d1\u5e03':1,'\u8fd0\u7ef4':1,'\u914d\u7f6e\u6587\u4ef6':1};"
                    + "function trim(){if(!(window.location.pathname||'').match(/\\/job\\/[^\\/]+/))return;"
                    + "document.querySelectorAll('.task-link-text').forEach(function(el){"
                    + "var t=(el.textContent||'').replace(/\\s+/g,' ').trim();"
                    + "if(!keep[t]){var task=el.closest('.task');if(task)task.style.display='none';}});"
                    + "}"
                    + "if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',trim);else trim();"
                    + "setTimeout(trim,300);setTimeout(trim,1200);"
                    + "})();"
                    // Logs -> /ops-report/
                    + "(function(){if(window.__martechOpsLogRedirectV2)return;window.__martechOpsLogRedirectV2=true;"
                    + "function buildBase(){var m=(window.location.pathname.match(/^(.*?\\/job\\/[^\\/]+\\/\\d+)/)||[])[1];"
                    + "if(m)return m;var a=document.querySelector('a.log-link,[href*=\"/console\"]');"
                    + "if(a){var hm=((a.getAttribute('href')||'').match(/^(.*?\\/job\\/[^\\/]+\\/\\d+)/)||[])[1];if(hm)return hm;}"
                    + "return null;}"
                    + "document.addEventListener('click',function(e){var t=e.target;if(!t||!t.closest)return;"
                    + "var a=t.closest('a.log-link');if(a){var base=buildBase();"
                    + "var h=a.getAttribute('href')||'';var m=h.match(/^(.*?\\/job\\/[^\\/]+\\/\\d+)\\//);"
                    + "if(m)base=m[1];if(base){e.preventDefault();e.stopImmediatePropagation();"
                    + "window.location.href=base+'/ops-report/';return;}}"
                    + "if(!document.querySelector('.cbwf-stage-view,.pipeline-stage-view,#pipeline-stage-view,#pipeline-box'))return;"
                    + "var n=t.closest('[cbwf-controller=\"stage-logs\"],.option,button,a,li,div,span');if(!n)return;"
                    + "var label=(n.textContent||'').replace(/\\s+/g,' ').trim();"
                    + "if(label!=='Logs'&&label.indexOf('Logs')!==0)return;"
                    + "var base=buildBase();if(!base)return;e.preventDefault();e.stopImmediatePropagation();"
                    + "window.location.href=base+'/ops-report/';},true);})();";

    @Override
    public String getIconFileName() {
        return null;
    }

    @Override
    public String getDisplayName() {
        return null;
    }

    @Override
    public String getUrlName() {
        return "martech-ops";
    }

    public void doScript(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
        rsp.setStatus(200);
        rsp.setContentType("application/javascript;charset=UTF-8");
        rsp.setHeader("Cache-Control", "no-store, max-age=0");
        rsp.getWriter().write(JS);
    }
}
