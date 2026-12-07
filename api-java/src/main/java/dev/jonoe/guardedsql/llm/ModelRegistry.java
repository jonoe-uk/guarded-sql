package dev.jonoe.guardedsql.llm;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Loads the shared models.yaml and builds providers on demand. */
public class ModelRegistry {
    private final Map<String, ModelConfig> configs = new LinkedHashMap<>();
    private final Map<String, LlmProvider> providers = new ConcurrentHashMap<>();
    private final Map<String, Function<ModelConfig, LlmProvider>> factories;
    private final String defaultModel;

    public ModelRegistry(List<ModelConfig> models, String defaultModel,
                         Map<String, Function<ModelConfig, LlmProvider>> factories) {
        for (ModelConfig m : models) {
            if (m.enabled()) {
                configs.put(m.id(), m);
            }
        }
        if (!configs.containsKey(defaultModel)) {
            throw new IllegalStateException("default model " + defaultModel + " is not registered");
        }
        this.defaultModel = defaultModel;
        this.factories = factories;
    }

    @SuppressWarnings("unchecked")
    public static List<ModelConfig> parse(InputStream yaml) {
        Map<String, Object> doc = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        List<ModelConfig> out = new ArrayList<>();
        for (Object m : (List<Object>) doc.get("models")) {
            out.add(ModelConfig.fromMap((Map<String, Object>) m));
        }
        return out;
    }

    public String defaultModel() {
        return defaultModel;
    }

    public List<ModelConfig> list() {
        return List.copyOf(configs.values());
    }

    public boolean has(String id) {
        return configs.containsKey(id);
    }

    public ModelConfig config(String id) {
        return configs.get(id);
    }

    public LlmProvider provider(String id) {
        return providers.computeIfAbsent(id, k -> {
            ModelConfig c = configs.get(k);
            Function<ModelConfig, LlmProvider> f = factories.get(c.provider());
            if (f == null) {
                throw new IllegalStateException("no provider registered for " + c.provider());
            }
            return f.apply(c);
        });
    }
}
