#include <sys/types.h>
#include <android/log.h>
#include <pthread.h>
#include <sys/system_properties.h>
#include <cstdlib>
#include <cstring>
#include <unistd.h>

#include "zygisk.hpp"
#include "payload.hpp"

namespace {
constexpr char tag[] = "HuaweiEarbudsNative";
constexpr char system_ui[] = "com.android.systemui";
constexpr char milink[] = "com.milink.service";
constexpr char milink_ui[] = "com.milink.service:ui";

bool matches_property(const char *key, const char *expected) {
    char value[PROP_VALUE_MAX] = {};
    return __system_property_get(key, value) > 0 && std::strcmp(value, expected) == 0;
}

bool supports_os() {
    char version[PROP_VALUE_MAX] = {};
    if (__system_property_get("ro.mi.os.version.incremental", version) == 0) {
        __system_property_get("ro.build.version.incremental", version);
    }
    if (std::strncmp(version, "OS4.", 4) != 0 || version[4] < '0' || version[4] > '9') return false;
    char sdk[PROP_VALUE_MAX] = {};
    __system_property_get("ro.build.version.sdk", sdk);
    if (sdk[0] < '0' || sdk[0] > '9') return false;
    char *end;
    long api = std::strtol(sdk, &end, 10);
    return *end == '\0' && api >= 34;
}

bool clear_exception(JNIEnv *env, const char *operation) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_WARN, tag, "Unable to %s", operation);
    return true;
}

bool belongs_to_milink(JNIEnv *env, jstring data_dir) {
    if (data_dir == nullptr) return false;
    const char *path = env->GetStringUTFChars(data_dir, nullptr);
    if (path == nullptr) return false;
    const char *name = std::strrchr(path, '/');
    bool matches = name != nullptr && std::strcmp(name + 1, milink) == 0;
    env->ReleaseStringUTFChars(data_dir, path);
    return matches;
}

class EarbudsModule : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api *api, JNIEnv *env) override {
        api_ = api;
        env_ = env;
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs *args) override {
        if (args->nice_name != nullptr) {
            const char *name = env_->GetStringUTFChars(args->nice_name, nullptr);
            if (name != nullptr) {
                if (std::strcmp(name, system_ui) == 0 && args->uid == 1000) process_ = system_ui;
                if (args->uid >= 10000 && (std::strcmp(name, milink_ui) == 0 || std::strcmp(name, milink) == 0)
                        && belongs_to_milink(env_, args->app_data_dir)) {
                    process_ = std::strcmp(name, milink_ui) == 0 ? milink_ui : milink;
                }
                env_->ReleaseStringUTFChars(args->nice_name, name);
            }
            clear_exception(env_, "read process name");
        }
        if (process_ != nullptr && supports_os()) return;
        process_ = nullptr;
        api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

    void preServerSpecialize(zygisk::ServerSpecializeArgs *) override {
        api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs *) override {
        if (process_ == nullptr) return;
        if (env_->GetJavaVM(&vm_) != JNI_OK) return;
        pthread_t thread;
        if (pthread_create(&thread, nullptr, launch, this) == 0) {
            pthread_detach(thread);
        } else {
            __android_log_print(ANDROID_LOG_WARN, tag, "Unable to start native panel loader");
        }
    }

private:
    zygisk::Api *api_ = nullptr;
    JNIEnv *env_ = nullptr;
    JavaVM *vm_ = nullptr;
    const char *process_ = nullptr;

    static void *launch(void *argument) {
        auto module = static_cast<EarbudsModule *>(argument);
        while (!matches_property("sys.boot_completed", "1")) usleep(500000);
        JNIEnv *env = nullptr;
        if (module->vm_->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
        if (env->PushLocalFrame(20) == JNI_OK) {
            module->load(env);
            env->PopLocalFrame(nullptr);
        }
        module->vm_->DetachCurrentThread();
        return nullptr;
    }

    void load(JNIEnv *env) {
        jclass looper = env->FindClass("android/os/Looper");
        if (clear_exception(env, "find Android Looper")) return;
        jmethodID main_loop = env->GetStaticMethodID(looper, "getMainLooper", "()Landroid/os/Looper;");
        if (clear_exception(env, "find Android main Looper")) return;
        bool ready = false;
        for (int attempt = 0; attempt < 100; ++attempt) {
            jobject main = env->CallStaticObjectMethod(looper, main_loop);
            if (clear_exception(env, "query Android main Looper")) return;
            if (main != nullptr) {
                ready = true;
                env->DeleteLocalRef(main);
                break;
            }
            usleep(100000);
        }
        if (!ready) {
            __android_log_print(ANDROID_LOG_WARN, tag, "Main Looper did not start in %s", process_);
            return;
        }

        jclass buffer_class = env->FindClass("java/nio/ByteBuffer");
        jclass dex_class = env->FindClass("dalvik/system/InMemoryDexClassLoader");
        if (clear_exception(env, "find Android class loader")) return;
        jmethodID wrap = env->GetStaticMethodID(buffer_class, "wrap", "([B)Ljava/nio/ByteBuffer;");
        jmethodID dex_init = env->GetMethodID(dex_class, "<init>", "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
        jmethodID load_class = env->GetMethodID(dex_class, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
        if (clear_exception(env, "resolve Android class loader")) return;

        auto length = static_cast<jsize>(sizeof(panel_dex));
        jbyteArray bytes = env->NewByteArray(length);
        if (clear_exception(env, "allocate panel payload") || bytes == nullptr) return;
        env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte *>(panel_dex));
        if (clear_exception(env, "copy panel payload")) return;
        jobject buffer = env->CallStaticObjectMethod(buffer_class, wrap, bytes);
        if (clear_exception(env, "wrap panel payload")) return;
        jobject loader = env->NewObject(dex_class, dex_init, buffer, nullptr);
        if (clear_exception(env, "open panel payload")) return;
        jstring class_name = env->NewStringUTF("local.earbuds.ksu.NativeEntry");
        if (clear_exception(env, "create entry class name")) return;
        auto entry = static_cast<jclass>(env->CallObjectMethod(loader, load_class, class_name));
        if (clear_exception(env, "load native panel entry")) return;
        jmethodID start = env->GetStaticMethodID(entry, "start", "(Ljava/lang/String;)V");
        if (clear_exception(env, "find native panel entry")) return;
        jstring process = env->NewStringUTF(process_);
        if (clear_exception(env, "create process name")) return;
        env->CallStaticVoidMethod(entry, start, process);
        clear_exception(env, "start native panel");
    }
};
}

REGISTER_ZYGISK_MODULE(EarbudsModule)
