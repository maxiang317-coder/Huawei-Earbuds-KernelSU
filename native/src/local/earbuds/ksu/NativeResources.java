package local.earbuds.ksu;

import android.content.res.Resources;
import android.view.View;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

final class NativeResources {
    private static final Map<Resources, Map<String, Integer>> IDS = new WeakHashMap<>();

    private NativeResources() {}

    // These lookups run on the main thread. Each plugin Resources instance has its own table.
    static int id(View view, String owner, String name) {
        return lookup(view.getResources(), owner, "id", name);
    }

    static View find(View root, String owner, String name) {
        int id = id(root, owner, name);
        return id == 0 ? null : root.findViewById(id);
    }

    static int lookup(Resources resources, String owner, String type, String name) {
        Map<String, Integer> ids = IDS.computeIfAbsent(resources, ignored -> new HashMap<>());
        String key = owner + ":" + type + "/" + name;
        return ids.computeIfAbsent(key, ignored -> resources.getIdentifier(name, type, owner));
    }
}
