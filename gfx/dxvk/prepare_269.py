#!/usr/bin/env python3
"""Prepare Digger1955/dxvk-gplall (DXVK 2.6.9 Vulkan 1.3 + GPL + Async + Low Latency)
for Android arm64 DXVK-Native shared library build (libhp_dxvk_269.so).

Usage: prepare_269.py <src third_party/dxvk-gplall> <dst build/dxvk-269>
"""
import hashlib, pathlib, shutil, subprocess, sys

src = pathlib.Path(sys.argv[1]).resolve()
dst = pathlib.Path(sys.argv[2]).resolve()

if not (src / "src" / "dxvk").is_dir():
    sys.exit(f"Missing dxvk-gplall source at {src}")

if dst.exists():
    shutil.rmtree(dst)
dst.mkdir(parents=True)

for sub in ("include", "src"):
    shutil.copytree(src / sub, dst / sub, symlinks=True)

def replace(rel, old, new, optional=False):
    p = dst / rel
    t = p.read_text()
    if old not in t:
        if optional:
            return
        sys.exit(f"prepare_269.py: pattern not found in {rel}:\n{old[:200]}")
    p.write_text(t.replace(old, new, 1))

# 1. Generate version.h & buildenv.h
gen = dst / "generated"
gen.mkdir(exist_ok=True)
(gen / "version.h").write_text('#pragma once\n#define DXVK_VERSION "2.6.9-gplall-android"\n')
(gen / "buildenv.h").write_text(
    '#pragma once\n#define DXVK_TARGET "android-arm64"\n'
    '#define DXVK_COMPILER "clang"\n#define DXVK_COMPILER_VERSION "ndk"\n'
)

# 1b. AMD FidelityFX CAS (5-tap Contrast Adaptive Sharpening) in swapchain present shaders
#     Must be patched BEFORE step 2 compiles GLSL -> SPIR-V headers!
replace(
    "src/dxvk/shaders/dxvk_present_common.glsl",
    """layout(push_constant)
uniform present_info_t {
  ivec2 src_offset;
  ivec2 src_extent;
  ivec2 dst_offset;
  ivec2 cursor_offset;
  ivec2 cursor_extent;
};""",
    """layout(push_constant)
uniform present_info_t {
  ivec2 src_offset;
  ivec2 src_extent;
  ivec2 dst_offset;
  ivec2 cursor_offset;
  ivec2 cursor_extent;
  float cas_sharpness;
  uint  cas_pad;
};""",
)
replace(
    "src/dxvk/shaders/dxvk_present_common.glsl",
    "vec4 sc_rgb_to_output(vec4 color) {",
    """vec4 apply_cas_269(vec4 center, ivec2 coord) {
  if (cas_sharpness <= 0.001f)
    return center;
  ivec2 lo = src_offset;
  ivec2 hi = src_offset + src_extent - ivec2(1);
  vec3 e = center.rgb;
  vec3 b = input_to_sc_rgb(texelFetch(s_image, clamp(coord + ivec2( 0, -1), lo, hi), 0)).rgb;
  vec3 d = input_to_sc_rgb(texelFetch(s_image, clamp(coord + ivec2(-1,  0), lo, hi), 0)).rgb;
  vec3 f = input_to_sc_rgb(texelFetch(s_image, clamp(coord + ivec2( 1,  0), lo, hi), 0)).rgb;
  vec3 h = input_to_sc_rgb(texelFetch(s_image, clamp(coord + ivec2( 0,  1), lo, hi), 0)).rgb;
  vec3 mn = min(min(min(d, e), min(f, b)), h);
  vec3 mx = max(max(max(d, e), max(f, b)), h);
  vec3 amp = clamp(min(mn, max(vec3(0.0f), 1.0f - mx)) / max(mx, vec3(1e-5f)), 0.0f, 1.0f);
  amp = sqrt(amp);
  float peak = -1.0f / mix(8.0f, 5.0f, clamp(cas_sharpness, 0.0f, 1.0f));
  vec3 w = amp * peak;
  vec3 rcpW = 1.0f / (1.0f + 4.0f * w);
  vec3 sharp = (b * w + d * w + f * w + h * w + e) * rcpW;
  return vec4(max(sharp, vec3(0.0f)), center.a);
}


vec4 sc_rgb_to_output(vec4 color) {""",
)
replace(
    "src/dxvk/shaders/dxvk_present_frag.frag",
    """  o_color = input_to_sc_rgb(texelFetch(s_image, coord, 0));
  o_color = composite_image(o_color);""",
    """  o_color = input_to_sc_rgb(texelFetch(s_image, coord, 0));
  o_color = apply_cas_269(o_color, coord);
  o_color = composite_image(o_color);""",
)
replace(
    "src/dxvk/shaders/dxvk_present_frag_blit.frag",
    """  o_color = composite_image(o_color);""",
    """  o_color = apply_cas_269(o_color, i_coord);
  o_color = composite_image(o_color);""",
)

# 2. Compile built-in GLSL shaders (Vulkan 1.3) to C header arrays
shader_dirs = ("src/dxvk/shaders", "src/dxvk/hud/shaders", "src/d3d11/shaders")
n_sh = 0
for d in shader_dirs:
    sd = dst / d
    if not sd.is_dir():
        continue
    for sh in sorted(sd.iterdir()):
        if sh.suffix not in (".comp", ".frag", ".vert", ".geom"):
            continue
        spv = gen / (sh.stem + ".spv")
        hdr = gen / (sh.stem + ".h")
        subprocess.run(
            ["glslangValidator", "--quiet", "--target-env", "vulkan1.3", str(sh), "-o", str(spv)],
            check=True,
        )
        subprocess.run(
            ["glslangValidator", "--quiet", "--target-env", "vulkan1.3", "--vn", sh.stem, str(sh), "-o", str(hdr)],
            check=True,
        )
        n_sh += 1
print(f"[dxvk-269] compiled {n_sh} built-in shaders for Vulkan 1.3")

# 3. Custom Vulkan driver hook (libadrenotools Turnip / custom .so) in vulkan_loader.cpp
replace(
    "src/vulkan/vulkan_loader.cpp",
    "  static std::pair<HMODULE, PFN_vkGetInstanceProcAddr> loadVulkanLibrary() {",
    '  static PFN_vkGetInstanceProcAddr g_android_gipa = nullptr;\n'
    '  extern "C" void dxvkAndroidSetInstanceProcAddr(void* entry) {\n'
    '    g_android_gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(entry);\n'
    '  }\n\n'
    '  static std::pair<HMODULE, PFN_vkGetInstanceProcAddr> loadVulkanLibrary() {\n'
    '    if (g_android_gipa)\n'
    '      return std::make_pair(nullptr, g_android_gipa);\n',
)

# 4. Forward DXVK Logger::emitMsg to host runtime.log with deduplication
replace(
    "src/util/log/log.cpp",
    "  void Logger::emitMsg(LogLevel level, const std::string& message) {",
    '  extern "C" void hp_dxvk_log(int level, const char* line);\n\n'
    '  void Logger::emitMsg(LogLevel level, const std::string& message) {\n'
    '    if (level >= LogLevel::Warn)\n'
    '      hp_dxvk_log(int(level), message.c_str());\n',
)

# 5. Wire Win32 Semaphore / Event / CloseHandle compatibility to host Win64 runtime handles
replace(
    "src/util/util_win32_compat.h",
    """inline HANDLE CreateSemaphoreA(
        SECURITY_ATTRIBUTES*  lpSemaphoreAttributes,
        LONG                  lInitialCount,
        LONG                  lMaximumCount,
        LPCSTR                lpName) {
/*
  dxvk::Logger::warn("CreateSemaphoreA not implemented.");
*/
  return nullptr;
}""",
    """extern "C" {
  void* hp_dxvk_sem_create(uint32_t initial, uint32_t max);
  void  hp_dxvk_sem_release(void* h);
  void  hp_dxvk_event_set(void* h);
  void  hp_dxvk_handle_close(void* h);
}

inline HANDLE CreateSemaphoreA(
        SECURITY_ATTRIBUTES*  lpSemaphoreAttributes,
        LONG                  lInitialCount,
        LONG                  lMaximumCount,
        LPCSTR                lpName) {
  (void)lpSemaphoreAttributes; (void)lpName;
  return reinterpret_cast<HANDLE>(hp_dxvk_sem_create(
    uint32_t(lInitialCount > 0 ? lInitialCount : 0),
    uint32_t(lMaximumCount > 0 ? lMaximumCount : 1)));
}""",
)
replace(
    "src/util/util_win32_compat.h",
    """inline BOOL ReleaseSemaphore(
        HANDLE hSemaphore,
        LONG   lReleaseCount,
        LONG*  lpPreviousCount) {
/*
  dxvk::Logger::warn("ReleaseSemaphore not implemented.");
*/
  return FALSE;
}

inline BOOL SetEvent(HANDLE hEvent) {
/*
  dxvk::Logger::warn("SetEvent not implemented.");
*/
  return FALSE;
}""",
    """inline BOOL ReleaseSemaphore(
        HANDLE hSemaphore,
        LONG   lReleaseCount,
        LONG*  lpPreviousCount) {
  if (lpPreviousCount) *lpPreviousCount = 0;
  if (!hSemaphore) return FALSE;
  for (LONG i = 0; i < lReleaseCount; i++)
    hp_dxvk_sem_release(hSemaphore);
  return TRUE;
}

inline BOOL SetEvent(HANDLE hEvent) {
  if (!hEvent) return FALSE;
  hp_dxvk_event_set(hEvent);
  return TRUE;
}""",
)
replace(
    "src/util/util_win32_compat.h",
    """inline BOOL CloseHandle(HANDLE hObject) {
/*
  dxvk::Logger::warn("CloseHandle not implemented.");
*/
  return FALSE;
}""",
    """inline BOOL CloseHandle(HANDLE hObject) {
  if (hObject) hp_dxvk_handle_close(hObject);
  return TRUE;
}""",
)

# 6. Register HpAndroidWSI in wsi_platform.h & wsi_platform.cpp (default on Android)
replace(
    "src/wsi/wsi_platform.h",
    "#if defined(DXVK_WSI_WIN32)\n  extern WsiBootstrap Win32WSI;\n#endif",
    "#if defined(DXVK_WSI_HP)\n  extern WsiBootstrap HpAndroidWSI;\n#endif\n"
    "#if defined(DXVK_WSI_WIN32)\n  extern WsiBootstrap Win32WSI;\n#endif",
)
replace(
    "src/wsi/wsi_platform.cpp",
    "#if defined(DXVK_WSI_WIN32)\n    &Win32WSI,\n#endif",
    "#if defined(DXVK_WSI_HP)\n    &HpAndroidWSI,\n#endif\n"
    "#if defined(DXVK_WSI_WIN32)\n    &Win32WSI,\n#endif",
)
replace(
    "src/wsi/wsi_platform.cpp",
    '#if defined(DXVK_WSI_WIN32)\n        hint = "Win32";\n#else\n        throw DxvkError("DXVK_WSI_DRIVER environment variable unset");\n#endif',
    '#if defined(DXVK_WSI_HP)\n        hint = "HP";\n#elif defined(DXVK_WSI_WIN32)\n        hint = "Win32";\n#else\n        throw DxvkError("DXVK_WSI_DRIVER environment variable unset");\n#endif',
)

# 7. Stub wsi_edid.cpp on Android (no libdisplay-info dependency needed)
(dst / "src" / "wsi" / "wsi_edid.cpp").write_text(
    '#include "wsi_edid.h"\n'
    'namespace dxvk::wsi {\n'
    '  std::optional<WsiDisplayMetadata> parseColorimetryInfo(const WsiEdidData&) {\n'
    '    return std::nullopt;\n'
    '  }\n'
    '}\n'
)

# 8. Android ANativeWindow surface-generation tracking in dxvk_presenter.h/.cpp
replace(
    "src/dxvk/dxvk_presenter.h",
    "    VkSurfaceKHR                m_surface     = VK_NULL_HANDLE;",
    "    VkSurfaceKHR                m_surface     = VK_NULL_HANDLE;\n"
    "    uint64_t                    m_surfaceGen  = 0;",
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    '#include "dxvk_presenter.h"',
    '#include "dxvk_presenter.h"\n\n'
    'extern "C" uint64_t hp_wsi_surface_gen(void);',
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    "    if (m_surface) {\n      vr = createSwapChain();",
    "    if (m_surface && m_surfaceGen != hp_wsi_surface_gen()) {\n"
    "      destroySurface();\n"
    "    }\n"
    "    if (m_surface) {\n      vr = createSwapChain();",
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    "    if (!m_surface) {\n      vr = createSurface();",
    "    if (!m_surface) {\n      m_surfaceGen = hp_wsi_surface_gen();\n      vr = createSurface();",
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    "  void Presenter::updateSwapChain() {\n    if (m_dirtySurface || m_dirtySwapchain) {",
    "  void Presenter::updateSwapChain() {\n"
    "    if (m_surface && m_surfaceGen != hp_wsi_surface_gen())\n"
    "      m_dirtySurface = true;\n"
    "    if (m_dirtySurface || m_dirtySwapchain) {",
    optional=True,
)

# 9. Android: ignore VK_SUBOPTIMAL_KHR (landscape preTransform mismatch) and cap swapchain image bloat
replace(
    "src/dxvk/dxvk_presenter.cpp",
    """    if (m_acquireStatus != VK_SUCCESS && m_swapchain)
      Logger::info(str::format("Presenter: Got ", m_acquireStatus, ", recreating swapchain"));

    // If the swap chain is out of date, recreate it and retry. It
    // is possible that we do not get a new swap chain here, e.g.
    // because the window is minimized.
    if (m_acquireStatus != VK_SUCCESS || !m_swapchain) {""",
    """    if (m_acquireStatus != VK_SUCCESS && m_acquireStatus != VK_SUBOPTIMAL_KHR && m_swapchain)
      Logger::info(str::format("Presenter: Got ", m_acquireStatus, ", recreating swapchain"));

    // On Android landscape surfaces, VK_SUBOPTIMAL_KHR is returned every frame due to
    // IDENTITY preTransform vs compositor rotation. Only recreate on actual errors.
    if ((m_acquireStatus != VK_SUCCESS && m_acquireStatus != VK_SUBOPTIMAL_KHR) || !m_swapchain) {""",
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    """    if (status == VK_SUCCESS) {
      PresenterSync& nextSync = m_semaphores.at(m_frameIndex);""",
    """    if (status == VK_SUCCESS || status == VK_SUBOPTIMAL_KHR) {
      PresenterSync& nextSync = m_semaphores.at(m_frameIndex);""",
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    """    if (status != VK_SUCCESS) {
      Logger::info(str::format("Presenter: Got ", status, ", recreating swapchain"));

      m_dirtySwapchain = true;
    }""",
    """    if (status != VK_SUCCESS && status != VK_SUBOPTIMAL_KHR) {
      Logger::info(str::format("Presenter: Got ", status, ", recreating swapchain"));

      m_dirtySwapchain = true;
    }""",
)
replace(
    "src/dxvk/dxvk_presenter.cpp",
    "    uint32_t count = options.minSwapchainLatency ? minImageCount : (minImageCount + 1);",
    "    uint32_t count = (options.minSwapchainLatency || minImageCount >= 3u) ? minImageCount : (minImageCount + 1);",
)

# 10. Android/ARM64: portable prefetch shim, 32 MiB chunk cap, AND thread-safety lock in import*Resource()
replace(
    "src/dxvk/dxvk_memory.cpp",
    "#include <xmmintrin.h>",
    "#if defined(__x86_64__) || defined(__i386__)\n#include <xmmintrin.h>\n#else\n#define _MM_HINT_T0 3\nstatic inline void _mm_prefetch(const char* p, int) { __builtin_prefetch(p, 0, 3); }\n#endif",
)
replace(
    "src/dxvk/dxvk_memory.cpp",
    "VkDeviceSize chunkSize = MaxChunkSize;",
    "VkDeviceSize chunkSize = 32u << 20;",
    optional=True,
)
replace(
    "src/dxvk/dxvk_memory.cpp",
    """  Rc<DxvkResourceAllocation> DxvkMemoryAllocator::importBufferResource(
    const VkBufferCreateInfo&         createInfo,
    const DxvkAllocationInfo&         allocationInfo,
    const DxvkBufferImportInfo&       importInfo) {
    Rc<DxvkResourceAllocation> allocation = m_allocationPool.create(this, nullptr);""",
    """  Rc<DxvkResourceAllocation> DxvkMemoryAllocator::importBufferResource(
    const VkBufferCreateInfo&         createInfo,
    const DxvkAllocationInfo&         allocationInfo,
    const DxvkBufferImportInfo&       importInfo) {
    std::unique_lock lock(m_mutex);
    Rc<DxvkResourceAllocation> allocation = m_allocationPool.create(this, nullptr);""",
)
replace(
    "src/dxvk/dxvk_memory.cpp",
    """  Rc<DxvkResourceAllocation> DxvkMemoryAllocator::importImageResource(
    const VkImageCreateInfo&          createInfo,
    const DxvkAllocationInfo&         allocationInfo,
          VkImage                     imageHandle) {
    Rc<DxvkResourceAllocation> allocation = m_allocationPool.create(this, nullptr);""",
    """  Rc<DxvkResourceAllocation> DxvkMemoryAllocator::importImageResource(
    const VkImageCreateInfo&          createInfo,
    const DxvkAllocationInfo&         allocationInfo,
          VkImage                     imageHandle) {
    std::unique_lock lock(m_mutex);
    Rc<DxvkResourceAllocation> allocation = m_allocationPool.create(this, nullptr);""",
)

# 11. Single shared library: avoid duplicate Logger::s_instance between d3d11_main and dxgi_main
replace(
    "src/dxgi/dxgi_main.cpp",
    '  Logger Logger::s_instance("dxgi.log");\n',
    '  // logger instance: see d3d11_main.cpp (single library)\n',
)

# 12. Quiet harmless stubbed EDID metadata warning
replace(
    "src/dxgi/dxgi_output.cpp",
    'Logger::err("DXGI: Failed to parse display metadata + colorimetry info, using blank.");',
    'Logger::info("DXGI: Using default display metadata on Android WSI.");',
)

# 13. Persistent on-disk VkPipelineCache for DXVK 2.6.9 (saves compiled GPU binaries across restarts)
replace(
    "src/dxvk/dxvk_device.h",
    """    void waitForIdle();
    
  private:""",
    """    void waitForIdle();

    VkPipelineCache hpPipelineCache() const { return m_hpPipeCache; }
    void saveHpPipelineCache();
    
  private:""",
)
replace(
    "src/dxvk/dxvk_device.h",
    """    Rc<vk::DeviceFn>            m_vkd;
    D3DKMT_HANDLE               m_kmtLocal = 0;""",
    """    Rc<vk::DeviceFn>            m_vkd;
    VkPipelineCache             m_hpPipeCache = VK_NULL_HANDLE;
    D3DKMT_HANDLE               m_kmtLocal = 0;
    static VkPipelineCache initHpPipelineCache(const Rc<vk::DeviceFn>& vkd);""",
)
replace(
    "src/dxvk/dxvk_device.cpp",
    '#include "framepacer/dxvk_framepacer.h"\n',
    """#include "framepacer/dxvk_framepacer.h"
#include <cstdio>
#include <cstdlib>
#include <vector>

extern "C" const char* hp_userdir(void);
static dxvk::DxvkDevice* g_hpPipeCacheDev = nullptr;
static dxvk::mutex g_hpPipeCacheMu;
extern "C" void hp_dxvk_save_pipeline_cache(void) {
  std::lock_guard<dxvk::mutex> lk(g_hpPipeCacheMu);
  if (g_hpPipeCacheDev) g_hpPipeCacheDev->saveHpPipelineCache();
}
""",
)
replace(
    "src/dxvk/dxvk_device.cpp",
    """    m_vkd               (vkd),
    m_debugFlags        (instance->debugFlags()),""",
    """    m_vkd               (vkd),
    m_hpPipeCache       (initHpPipelineCache(vkd)),
    m_debugFlags        (instance->debugFlags()),""",
)
replace(
    "src/dxvk/dxvk_device.cpp",
    """      else
        m_kmtLocal = create.hDevice;
    }

  }""",
    """      else
        m_kmtLocal = create.hDevice;
    }
    {
      std::lock_guard<dxvk::mutex> lk(g_hpPipeCacheMu);
      g_hpPipeCacheDev = this;
    }
  }

  static std::string hpPipeCachePath() {
    const char* dir = std::getenv("DXVK_STATE_CACHE_PATH");
    if (dir && *dir) return std::string(dir) + "/vk_pipeline.cache";
    const char* u = hp_userdir();
    if (u && *u) return std::string(u) + "/dxvk269_cache/vk_pipeline.cache";
    return std::string();
  }

  VkPipelineCache DxvkDevice::initHpPipelineCache(const Rc<vk::DeviceFn>& vkd) {
    std::vector<char> blob;
    std::string p = hpPipeCachePath();
    if (!p.empty()) {
      FILE* f = std::fopen(p.c_str(), "rb");
      if (f) {
        if (std::fseek(f, 0, SEEK_END) == 0) {
          long sz = std::ftell(f);
          if (sz > 0 && sz < (128l << 20)) {
            std::rewind(f);
            blob.resize(size_t(sz));
            if (std::fread(blob.data(), 1, blob.size(), f) != blob.size()) blob.clear();
          }
        }
        std::fclose(f);
      }
    }
    VkPipelineCacheCreateInfo ci = { VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO };
    ci.initialDataSize = blob.size();
    ci.pInitialData = blob.empty() ? nullptr : blob.data();
    VkPipelineCache cache = VK_NULL_HANDLE;
    if (vkd->vkCreatePipelineCache(vkd->device(), &ci, nullptr, &cache) == VK_SUCCESS) {
      Logger::info(str::format("DXVK-269: VkPipelineCache loaded (", blob.size() / 1024, " KiB)"));
      return cache;
    }
    return VK_NULL_HANDLE;
  }

  void DxvkDevice::saveHpPipelineCache() {
    if (!m_hpPipeCache) return;
    std::string p = hpPipeCachePath();
    if (p.empty()) return;
    size_t sz = 0;
    if (m_vkd->vkGetPipelineCacheData(m_vkd->device(), m_hpPipeCache, &sz, nullptr) != VK_SUCCESS || sz == 0)
      return;
    std::vector<char> blob(sz);
    if (m_vkd->vkGetPipelineCacheData(m_vkd->device(), m_hpPipeCache, &sz, blob.data()) != VK_SUCCESS || sz == 0)
      return;
    std::string tmp = p + ".tmp";
    FILE* f = std::fopen(tmp.c_str(), "wb");
    if (!f) return;
    bool ok = (std::fwrite(blob.data(), 1, sz, f) == sz);
    std::fclose(f);
    if (ok) std::rename(tmp.c_str(), p.c_str());
    else std::remove(tmp.c_str());
  }""",
)
replace(
    "src/dxvk/dxvk_device.cpp",
    """    // Stop workers explicitly in order to prevent
    // access to structures that are being destroyed.
    m_objects.pipelineManager().stopWorkerThreads();
  }""",
    """    // Stop workers explicitly in order to prevent
    // access to structures that are being destroyed.
    m_objects.pipelineManager().stopWorkerThreads();

    {
      std::lock_guard<dxvk::mutex> lk(g_hpPipeCacheMu);
      if (g_hpPipeCacheDev == this) g_hpPipeCacheDev = nullptr;
    }
    saveHpPipelineCache();
    if (m_hpPipeCache) {
      m_vkd->vkDestroyPipelineCache(m_vkd->device(), m_hpPipeCache, nullptr);
      m_hpPipeCache = VK_NULL_HANDLE;
    }
  }""",
)
replace(
    "src/dxvk/dxvk_graphics.cpp",
    "vk->vkCreateGraphicsPipelines(vk->device(), VK_NULL_HANDLE, 1, &info, nullptr, &pipeline);",
    "vk->vkCreateGraphicsPipelines(vk->device(), m_device->hpPipelineCache(), 1, &info, nullptr, &pipeline);",
)
replace(
    "src/dxvk/dxvk_shader.cpp",
    "vk->vkCreateGraphicsPipelines(vk->device(), VK_NULL_HANDLE, 1, &info, nullptr, &pipeline);",
    "vk->vkCreateGraphicsPipelines(vk->device(), m_device->hpPipelineCache(), 1, &info, nullptr, &pipeline);",
)
replace(
    "src/dxvk/dxvk_shader.cpp",
    "vk->vkCreateComputePipelines(vk->device(), VK_NULL_HANDLE, 1, &info, nullptr, &pipeline);",
    "vk->vkCreateComputePipelines(vk->device(), m_device->hpPipelineCache(), 1, &info, nullptr, &pipeline);",
)
replace(
    "src/dxvk/dxvk_compute.cpp",
    """    VkResult vr = vk->vkCreateComputePipelines(vk->device(),
          VK_NULL_HANDLE, 1, &info, nullptr, &pipeline);""",
    """    VkResult vr = vk->vkCreateComputePipelines(vk->device(),
          m_device->hpPipelineCache(), 1, &info, nullptr, &pipeline);""",
)

# 14. Wire live AMD FidelityFX CAS push constant in DxvkSwapchainBlitter (HP_CAS_SHARPEN + hp_dxvk_cas_set)
replace(
    "src/dxvk/dxvk_swapchain_blitter.h",
    """    struct PushConstants {
      VkOffset2D srcOffset;
      VkExtent2D srcExtent;
      VkOffset2D dstOffset;
      VkOffset2D cursorOffset;
      VkExtent2D cursorExtent;
    };""",
    """    struct PushConstants {
      VkOffset2D srcOffset;
      VkExtent2D srcExtent;
      VkOffset2D dstOffset;
      VkOffset2D cursorOffset;
      VkExtent2D cursorExtent;
      float      casSharpness;
      uint32_t   casPad;
    };""",
)
replace(
    "src/dxvk/dxvk_swapchain_blitter.cpp",
    '#include "dxvk_swapchain_blitter.h"',
    """#include "dxvk_swapchain_blitter.h"
#include <algorithm>
#include <atomic>
#include <cstdlib>

static std::atomic<float> g_hp_cas_sharpness{-1.0f};
extern "C" void hp_dxvk_cas_set(float s) {
  g_hp_cas_sharpness.store(std::clamp(s, 0.0f, 1.0f), std::memory_order_relaxed);
}
static inline float hp_dxvk_cas_get() {
  float v = g_hp_cas_sharpness.load(std::memory_order_relaxed);
  if (v < 0.0f) {
    const char* e = std::getenv("HP_CAS_SHARPEN");
    v = (e && *e) ? std::clamp(float(std::atof(e)), 0.0f, 1.0f) : 0.0f;
    g_hp_cas_sharpness.store(v, std::memory_order_relaxed);
  }
  return v;
}""",
)
replace(
    "src/dxvk/dxvk_swapchain_blitter.cpp",
    """    args.cursorOffset = m_cursorRect.offset;
    args.cursorExtent = m_cursorRect.extent;""",
    """    args.cursorOffset = m_cursorRect.offset;
    args.cursorExtent = m_cursorRect.extent;
    args.casSharpness = hp_dxvk_cas_get();
    args.casPad = 0u;""",
)

# 15. Optional FP16 (RelaxedPrecision) SPIR-V fragment ALU pass (HP_DXVK_FP16=1)
replace(
    "src/dxbc/dxbc_compiler.cpp",
    '#include "dxbc_compiler.h"',
    """#include "dxbc_compiler.h"
#include <cstdlib>

static inline bool hpFp16FragmentEnabled() {
  static int s_fp16 = -1;
  if (s_fp16 < 0) {
    const char* e = std::getenv("HP_DXVK_FP16");
    s_fp16 = (e && *e && std::atoi(e) != 0) ? 1 : 0;
  }
  return s_fp16 != 0;
}""",
)
replace(
    "src/dxbc/dxbc_compiler.cpp",
    """        } else {
          dst.id = m_module.opFMul(typeId, src.at(0).id, src.at(1).id);
          dst.id = m_module.opFAdd(typeId, dst.id, src.at(2).id);
        }""",
    """        } else {
          uint32_t mulId = m_module.opFMul(typeId, src.at(0).id, src.at(1).id);
          if (m_programInfo.type() == DxbcProgramType::PixelShader
           && dst.type.ctype == DxbcScalarType::Float32
           && !m_precise && hpFp16FragmentEnabled()
           && ins.dst[0].type != DxbcOperandType::OutputDepth
           && ins.dst[0].type != DxbcOperandType::OutputDepthGe
           && ins.dst[0].type != DxbcOperandType::OutputDepthLe)
            m_module.decorate(mulId, spv::DecorationRelaxedPrecision);
          dst.id = m_module.opFAdd(typeId, mulId, src.at(2).id);
        }""",
)
replace(
    "src/dxbc/dxbc_compiler.cpp",
    """    if (ins.controls.precise() || m_precise)
      m_module.decorate(dst.id, spv::DecorationNoContraction);""",
    """    if (ins.controls.precise() || m_precise) {
      m_module.decorate(dst.id, spv::DecorationNoContraction);
    } else if (m_programInfo.type() == DxbcProgramType::PixelShader
            && dst.type.ctype == DxbcScalarType::Float32
            && ins.op != DxbcOpcode::Mov
            && ins.dst[0].type != DxbcOperandType::OutputDepth
            && ins.dst[0].type != DxbcOperandType::OutputDepthGe
            && ins.dst[0].type != DxbcOperandType::OutputDepthLe
            && hpFp16FragmentEnabled()) {
      m_module.decorate(dst.id, spv::DecorationRelaxedPrecision);
    }""",
)
replace(
    "src/dxbc/dxbc_compiler.cpp",
    """      // Unconditionally mark as precise since the exact order of operation
      // matters for some games, even if the instruction itself is not marked
      // as precise.
      m_module.decorate(dst.id, spv::DecorationNoContraction);""",
    """      if (m_programInfo.type() == DxbcProgramType::PixelShader
       && dst.type.ctype == DxbcScalarType::Float32
       && !ins.controls.precise() && !m_precise
       && ins.dst[0].type != DxbcOperandType::OutputDepth
       && ins.dst[0].type != DxbcOperandType::OutputDepthGe
       && ins.dst[0].type != DxbcOperandType::OutputDepthLe
       && hpFp16FragmentEnabled()) {
        m_module.decorate(dst.id, spv::DecorationRelaxedPrecision);
      } else {
        m_module.decorate(dst.id, spv::DecorationNoContraction);
      }""",
)

# 16. Android TBDR optimizations in DXVK 2.6.9: disable robustBuffer/ImageAccess bounds overhead
#     when HP_DXVK_NO_ROBUST != "0" (keeping nullDescriptor=VK_TRUE) & default invariantPosition=false
replace(
    "src/dxvk/dxvk_device_info.cpp",
    "      ENABLE_FEATURE(core.features, robustBufferAccess, true),",
    "      ENABLE_FEATURE(core.features, robustBufferAccess, false),",
)
replace(
    "src/dxvk/dxvk_device_info.cpp",
    "      ENABLE_EXT_FEATURE(extRobustness2, robustBufferAccess2, true),",
    "      ENABLE_EXT_FEATURE(extRobustness2, robustBufferAccess2, false),",
)
replace(
    "src/dxvk/dxvk_device_info.cpp",
    """    enableFeaturesAndExtensions();
    enableQueues();""",
    """    enableFeaturesAndExtensions();
    {
      const std::string hpNoRob = env::getEnvVar("HP_DXVK_NO_ROBUST");
#ifdef __ANDROID__
      const bool noRobust = hpNoRob.empty() || hpNoRob != "0";
#else
      const bool noRobust = !hpNoRob.empty() && hpNoRob != "0";
#endif
      if (noRobust) {
        m_featuresEnabled.core.features.robustBufferAccess = VK_FALSE;
        m_featuresEnabled.extRobustness2.robustBufferAccess2 = VK_FALSE;
        m_featuresEnabled.extRobustness2.robustImageAccess2 = VK_FALSE;
        Logger::info("DXVK-269: robustBuffer/ImageAccess disabled on Android (nullDescriptor kept)");
      }
    }
    enableQueues();""",
)
replace(
    "src/d3d11/d3d11_options.cpp",
    '    this->invariantPosition     = config.getOption<bool>("d3d11.invariantPosition", true);',
    '#ifdef __ANDROID__\n'
    '    this->invariantPosition     = config.getOption<bool>("d3d11.invariantPosition", false);\n'
    '#else\n'
    '    this->invariantPosition     = config.getOption<bool>("d3d11.invariantPosition", true);\n'
    '#endif',
)

# Record SHA256 of prepare_269.py for incremental builds
sha = hashlib.sha256(pathlib.Path(__file__).read_bytes()).hexdigest()
(dst / "PREPARE_269_SHA256").write_text(sha + "\n")
print(f"[dxvk-269] prepared {dst} cleanly (sha={sha[:12]})")
