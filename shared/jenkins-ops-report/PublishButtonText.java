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
        if (!(context instanceof Job)) {
            return null;
        }
        if (text == ParameterizedJobMixIn.BUILD_NOW_TEXT
                || text == ParameterizedJobMixIn.BUILD_WITH_PARAMETERS_TEXT) {
            return "发布";
        }
        return null;
    }
}
