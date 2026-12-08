// hp_vulkan_driver.cpp - Runtime Vulkan loader for Android with libadrenotools custom Adreno driver support.
#ifdef __ANDROID__
#include <adrenotools/driver.h>
#include <android/log.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <sys/stat.h>
#include <vulkan/vulkan.h>

#include <mutex>
#include <string>

namespace {
std::mutex g_cfg_mu;
std::string g_hook_lib_dir;
std::string g_driver_dir;
std::string g_driver_lib;
std::string g_mode = "system";
bool g_turbo = false;

std::once_flag g_vk_once;
void* g_vk_handle = nullptr;
PFN_vkGetInstanceProcAddr g_vk_get_instance_proc_addr = nullptr;
std::string g_active_driver_desc = "uninitialized";

std::string ensure_trailing_slash(const char* s) {
    if (!s || !s[0]) return {};
    std::string out(s);
    if (out.back() != '/') out.push_back('/');
    return out;
}
}  // namespace

extern "C" {

void hp_vk_set_driver_config(const char* hook_lib_dir, const char* driver_dir,
                             const char* driver_lib, const char* mode, int turbo) {
    std::lock_guard<std::mutex> lock(g_cfg_mu);
    g_hook_lib_dir = (hook_lib_dir && hook_lib_dir[0]) ? hook_lib_dir : "";
    g_driver_dir = ensure_trailing_slash(driver_dir);
    g_driver_lib = (driver_lib && driver_lib[0]) ? driver_lib : "";
    g_mode = (mode && mode[0]) ? mode : "system";
    g_turbo = (turbo != 0);
    __android_log_print(ANDROID_LOG_INFO, "theforest",
                        "[vulkan] config mode=%s dir=%s lib=%s hook=%s turbo=%d",
                        g_mode.c_str(),
                        g_driver_dir.empty() ? "-" : g_driver_dir.c_str(),
                        g_driver_lib.empty() ? "-" : g_driver_lib.c_str(),
                        g_hook_lib_dir.empty() ? "-" : g_hook_lib_dir.c_str(),
                        g_turbo ? 1 : 0);
}

const char* hp_vk_active_driver_info(void) {
    return g_active_driver_desc.c_str();
}

PFN_vkGetInstanceProcAddr hp_vk_get_instance_proc_addr(void) {
    std::call_once(g_vk_once, []() {
        std::string hook_dir;
        std::string drv_dir;
        std::string drv_lib;
        std::string mode;
        bool turbo = false;
        {
            std::lock_guard<std::mutex> lock(g_cfg_mu);
            hook_dir = g_hook_lib_dir;
            drv_dir = g_driver_dir;
            drv_lib = g_driver_lib;
            mode = g_mode;
            turbo = g_turbo;
        }

        if (const char* env_dir = getenv("TF_ADRENO_DRIVER_DIR"))
            drv_dir = ensure_trailing_slash(env_dir);
        if (const char* env_lib = getenv("TF_ADRENO_DRIVER_LIB"))
            drv_lib = env_lib;
        if (const char* env_hook = getenv("TF_ADRENO_HOOK_DIR"))
            hook_dir = env_hook;
        if (const char* env_turbo = getenv("TF_ADRENO_TURBO"))
            turbo = (atoi(env_turbo) != 0);

        if (turbo) {
            adrenotools_set_turbo(true);
            __android_log_print(ANDROID_LOG_INFO, "theforest",
                                "[vulkan] Adreno turbo clocks enabled");
        }

        if (!drv_dir.empty() && !drv_lib.empty() && !hook_dir.empty()) {
            std::string full_path = drv_dir + drv_lib;
            struct stat st {};
            if (stat(full_path.c_str(), &st) == 0) {
                void* handle = adrenotools_open_libvulkan(
                    RTLD_NOW | RTLD_LOCAL,
                    ADRENOTOOLS_DRIVER_CUSTOM,
                    nullptr,
                    hook_dir.c_str(),
                    drv_dir.c_str(),
                    drv_lib.c_str(),
                    nullptr,
                    nullptr);
                if (handle) {
                    auto proc = reinterpret_cast<PFN_vkGetInstanceProcAddr>(
                        dlsym(handle, "vkGetInstanceProcAddr"));
                    if (proc) {
                        g_vk_handle = handle;
                        g_vk_get_instance_proc_addr = proc;
                        g_active_driver_desc = "custom:" + mode + ":" + drv_lib;
                        __android_log_print(ANDROID_LOG_INFO, "theforest",
                                            "[vulkan] loaded custom Adreno driver %s%s (mode=%s)",
                                            drv_dir.c_str(), drv_lib.c_str(), mode.c_str());
                        return;
                    }
                    __android_log_print(ANDROID_LOG_WARN, "theforest",
                                        "[vulkan] custom driver %s opened but missing vkGetInstanceProcAddr",
                                        full_path.c_str());
                } else {
                    const char* err = dlerror();
                    __android_log_print(ANDROID_LOG_WARN, "theforest",
                                        "[vulkan] adrenotools_open_libvulkan failed for %s (%s); falling back to system libvulkan.so",
                                        full_path.c_str(), err ? err : "unknown");
                }
            } else {
                __android_log_print(ANDROID_LOG_WARN, "theforest",
                                    "[vulkan] custom driver file missing: %s; falling back to system libvulkan.so",
                                    full_path.c_str());
            }
        }

        void* sys_handle = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        auto sys_proc = sys_handle
            ? reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(sys_handle, "vkGetInstanceProcAddr"))
            : nullptr;
        g_vk_handle = sys_handle;
        g_vk_get_instance_proc_addr = sys_proc;
        g_active_driver_desc = (!drv_dir.empty() && !drv_lib.empty()) ? "fallback:system" : "system";
        __android_log_print(ANDROID_LOG_INFO, "theforest",
                            "[vulkan] loaded system libvulkan.so (%s, proc=%p)",
                            g_active_driver_desc.c_str(), reinterpret_cast<void*>(sys_proc));
    });
    return g_vk_get_instance_proc_addr;
}

}  // extern "C"
#endif
