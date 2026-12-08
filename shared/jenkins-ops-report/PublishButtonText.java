package martech.ops;

import hudson.Extension;
import hudson.model.Job;
import hudson.util.AlternativeUiTextProvider;
import jenkins.model.ParameterizedJobMixIn;

/** 全站把「Build / Build Now / Build with Parameters」显示成「发布」。 */
@Extension
public class PublishButtonText extends AlternativeUiTextProvider {
    @Override
    public <T> String getText(Message<T> text, T context) {
        if (text == ParameterizedJobMixIn.BUILD_NOW_TEXT && context instanceof Job) {
            return "发布";
        }
        return null;
    }
}
