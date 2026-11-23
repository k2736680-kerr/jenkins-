package martech.ops;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.CredentialsStore;
import com.cloudbees.plugins.credentials.SecretBytes;
import com.cloudbees.plugins.credentials.domains.Domain;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.plaincredentials.impl.FileCredentialsImpl;

/**
 * Upsert a Secret file credential from pipeline (plugin is ClassFilter-whitelisted).
 */
public final class ConfigSecrets {
    private ConfigSecrets() {}

    public static String upsert(String credId, String description, String fileName, byte[] data) throws Exception {
        if (credId == null || credId.isBlank()) {
            throw new IllegalArgumentException("credId empty");
        }
        if (data == null) {
            throw new IllegalArgumentException("data null");
        }
        String fn = (fileName == null || fileName.isBlank()) ? "config.yaml" : fileName;
        String desc = description == null ? "" : description;

        CredentialsStore store = null;
        for (CredentialsStore s : CredentialsProvider.lookupStores(Jenkins.get())) {
            // prefer the root Jenkins system store
            if (s.getContext() instanceof Jenkins) {
                store = s;
                break;
            }
            if (store == null) {
                store = s;
            }
        }
        if (store == null) {
            throw new IllegalStateException("no credentials store");
        }
        Domain domain = Domain.global();
        FileCredentialsImpl updated = new FileCredentialsImpl(
                CredentialsScope.GLOBAL,
                credId,
                desc,
                fn,
                SecretBytes.fromBytes(data)
        );
        FileCredentialsImpl current = null;
        for (var c : store.getCredentials(domain)) {
            if (c instanceof FileCredentialsImpl f && credId.equals(f.getId())) {
                current = f;
                break;
            }
        }
        if (current == null) {
            if (!store.addCredentials(domain, updated)) {
                throw new IllegalStateException("addCredentials failed for " + credId);
            }
            return "CRED_ADDED " + credId;
        }
        if (!store.updateCredentials(domain, current, updated)) {
            throw new IllegalStateException("updateCredentials failed for " + credId);
        }
        return "CRED_UPDATED " + credId;
    }
}
