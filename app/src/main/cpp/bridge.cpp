#include <jni.h>
#include <llama.h>
#include <clip.h>
#include <llava.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <ctime>
#include <mutex>
#include <string>
#include <vector>

namespace {

std::once_flag g_backend_init;

struct ModelSession {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    clip_ctx* clip = nullptr;
    std::vector<llama_token> kv_tokens;
    int n_ctx = 0;
    int n_batch = 512;
    int n_gpu_layers = 0;
    std::atomic<bool> abort_flag{false};
};

bool abort_callback(void* user_data) {
    auto* session = reinterpret_cast<ModelSession*>(user_data);
    return session && session->abort_flag.load(std::memory_order_relaxed);
}

void fail(JNIEnv* e, const char* msg) {
    if (!e->ExceptionCheck()) {
        e->ThrowNew(e->FindClass("java/lang/IllegalStateException"), msg);
    }
}

bool ensure_context(ModelSession* session, int requested_ctx, int decode_threads, int batch_threads) {
    const int target_ctx = std::clamp(requested_ctx, 512, 4096);
    const int d_threads = std::clamp(decode_threads, 1, 8);
    const int b_threads = std::clamp(batch_threads, d_threads, 8);

    if (session->ctx != nullptr && session->n_ctx >= target_ctx) {
        llama_set_n_threads(session->ctx, d_threads, b_threads);
        return true;
    }

    if (session->ctx != nullptr) {
        llama_free(session->ctx);
        session->ctx = nullptr;
        session->kv_tokens.clear();
        session->n_ctx = 0;
    }

    auto make_params = [&](bool use_fast_kv) {
        auto cp = llama_context_default_params();
        cp.n_ctx = target_ctx;
        cp.n_batch = std::min(target_ctx, 512);
        cp.n_ubatch = std::min<uint32_t>(cp.n_batch, 256);
        cp.n_threads = d_threads;
        cp.n_threads_batch = b_threads;
        cp.no_perf = true;
        cp.abort_callback = abort_callback;
        cp.abort_callback_data = session;
        if (use_fast_kv) {
            cp.flash_attn = true;
            cp.type_k = GGML_TYPE_Q8_0;
            cp.type_v = GGML_TYPE_Q8_0;
        }
        return cp;
    };

    // Prefer Flash Attention + Q8_0 KV cache (2x lower mobile RAM bandwidth); fallback cleanly if model rejects Q8_0 KV
    auto cp = make_params(true);
    session->ctx = llama_init_from_model(session->model, cp);
    if (!session->ctx) {
        cp = make_params(false);
        session->ctx = llama_init_from_model(session->model, cp);
    }
    if (!session->ctx) return false;

    session->n_ctx = target_ctx;
    session->n_batch = static_cast<int>(cp.n_batch);
    session->kv_tokens.clear();
    return true;
}

bool decode_slice(
    ModelSession* session,
    const llama_token* tokens,
    int count,
    int start_pos,
    bool compute_last_logit
) {
    if (count <= 0) return true;
    const int max_chunk = std::max(1, session->n_batch);
    llama_batch batch = llama_batch_init(std::min(count, max_chunk), 0, 1);

    int offset = 0;
    bool ok = true;
    while (offset < count) {
        if (session->abort_flag.load(std::memory_order_relaxed)) {
            ok = false;
            break;
        }
        const int chunk = std::min(max_chunk, count - offset);
        batch.n_tokens = chunk;
        for (int i = 0; i < chunk; i++) {
            batch.token[i] = tokens[offset + i];
            batch.pos[i] = start_pos + offset + i;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = 0;
            const bool is_last_overall = (offset + i == count - 1);
            batch.logits[i] = (compute_last_logit && is_last_overall) ? 1 : 0;
        }
        if (llama_decode(session->ctx, batch) != 0) {
            ok = false;
            break;
        }
        offset += chunk;
    }

    llama_batch_free(batch);
    return ok;
}

std::string format_chat_fallback(
    const char* tmpl,
    const std::vector<std::string>& roles,
    const std::vector<std::string>& bodies,
    bool add_assistant_prefix
) {
    const std::string t = tmpl ? std::string(tmpl) : std::string();
    std::string out;
    out.reserve(512);

    if (t.find("<|start_header_id|>") != std::string::npos) {
        for (size_t i = 0; i < roles.size(); i++) {
            out += "<|start_header_id|>" + roles[i] + "<|end_header_id|>\n\n" + bodies[i] + "<|eot_id|>";
        }
        if (add_assistant_prefix) out += "<|start_header_id|>assistant<|end_header_id|>\n\n";
    } else if (t.find("<start_of_turn>") != std::string::npos) {
        std::string sys_prefix;
        for (size_t i = 0; i < roles.size(); i++) {
            if (roles[i] == "system") {
                sys_prefix += bodies[i] + "\n";
                continue;
            }
            const std::string g_role = (roles[i] == "assistant") ? "model" : "user";
            out += "<start_of_turn>" + g_role + "\n";
            if (!sys_prefix.empty() && g_role == "user") {
                out += sys_prefix;
                sys_prefix.clear();
            }
            out += bodies[i] + "<end_of_turn>\n";
        }
        if (!sys_prefix.empty()) {
            out += "<start_of_turn>user\n" + sys_prefix + "<end_of_turn>\n";
        }
        if (add_assistant_prefix) out += "<start_of_turn>model\n";
    } else if (t.find("<|assistant|>") != std::string::npos) {
        for (size_t i = 0; i < roles.size(); i++) {
            out += "<|" + roles[i] + "|>\n" + bodies[i] + "<|end|>\n";
        }
        if (add_assistant_prefix) out += "<|assistant|>\n";
    } else {
        for (size_t i = 0; i < roles.size(); i++) {
            out += "<|im_start|>" + roles[i] + "\n" + bodies[i] + "<|im_end|>\n";
        }
        if (add_assistant_prefix) out += "<|im_start|>assistant\n";
    }
    return out;
}

std::string format_conversation(
    llama_model* model,
    const std::vector<std::string>& roles,
    const std::vector<std::string>& bodies,
    bool add_assistant_prefix
) {
    const char* tmpl = llama_model_chat_template(model, nullptr);
    std::string formatted;

    if (tmpl != nullptr) {
        std::vector<llama_chat_message> chat(roles.size());
        for (size_t i = 0; i < roles.size(); i++) {
            chat[i] = {roles[i].c_str(), bodies[i].c_str()};
        }
        int size = llama_chat_apply_template(tmpl, chat.data(), chat.size(), add_assistant_prefix, nullptr, 0);
        if (size > 0) {
            std::vector<char> buf(size + 1);
            int written = llama_chat_apply_template(tmpl, chat.data(), chat.size(), add_assistant_prefix, buf.data(), buf.size());
            if (written > 0 && written <= size) {
                formatted.assign(buf.data(), written);
            }
        }
    }

    if (formatted.empty()) {
        formatted = format_chat_fallback(tmpl, roles, bodies, add_assistant_prefix);
    }

    // For reasoning/thinking conversational models (Qwen3, DeepSeek-R1), skip slow hidden monologue for instant replies
    if (add_assistant_prefix && tmpl != nullptr) {
        const bool is_thinking =
            (std::strstr(tmpl, "<think>") != nullptr) ||
            (std::strstr(tmpl, "enable_thinking") != nullptr);
        if (is_thinking && formatted.find("</think>") == std::string::npos) {
            if (formatted.size() >= 7 && formatted.compare(formatted.size() - 7, 7, "<think>") == 0) {
                formatted += "\n\n</think>\n";
            } else {
                formatted += "<think>\n\n</think>\n";
            }
        }
    }
    return formatted;
}

std::vector<llama_token> tokenize_text(const llama_vocab* vocab, const std::string& text, bool add_bos = true) {
    int cap = static_cast<int>(text.size()) + 32;
    std::vector<llama_token> tokens(cap);
    int n = llama_tokenize(vocab, text.data(), static_cast<int32_t>(text.size()), tokens.data(), cap, add_bos, true);
    if (n < 0) {
        tokens.resize(-n + 8);
        n = llama_tokenize(vocab, text.data(), static_cast<int32_t>(text.size()), tokens.data(), static_cast<int32_t>(tokens.size()), add_bos, true);
    }
    if (n <= 0) return {};
    tokens.resize(n);
    return tokens;
}

std::string strip_think_and_stops(const std::string& raw, bool* hit_stop) {
    static const char* kStops[] = {
        "<|im_end|>",
        "<|eot_id|>",
        "<end_of_turn>",
        "<|end|>",
        "</s>",
        "<|endoftext|>",
        "\nUser:",
        "\nUtilizator:",
        "\nAssistant:",
        "\nuser\n",
    };

    std::string cleaned = raw;

    size_t t_start = cleaned.find("<think>");
    if (t_start != std::string::npos) {
        size_t t_end = cleaned.find("</think>", t_start);
        if (t_end != std::string::npos) {
            cleaned.erase(t_start, (t_end + 8) - t_start);
        } else {
            cleaned.erase(t_start);
        }
    }

    for (const char* stop : kStops) {
        size_t pos = cleaned.find(stop);
        if (pos != std::string::npos) {
            cleaned.erase(pos);
            if (hit_stop) *hit_stop = true;
        }
    }

    size_t first = cleaned.find_first_not_of(" \t\r\n");
    if (first == std::string::npos) return "";
    if (first > 0) cleaned.erase(0, first);

    // Drop any trailing incomplete multi-byte UTF-8 sequence (e.g. split Romanian diacritic across BPE tokens)
    if (!cleaned.empty()) {
        size_t len = cleaned.size();
        size_t cont = 0;
        while (cont < 3 && cont < len && (static_cast<unsigned char>(cleaned[len - 1 - cont]) & 0xC0) == 0x80) {
            cont++;
        }
        if (cont < len) {
            unsigned char lead = static_cast<unsigned char>(cleaned[len - 1 - cont]);
            size_t expected = 1;
            if ((lead & 0x80) == 0x00) expected = 1;
            else if ((lead & 0xE0) == 0xC0) expected = 2;
            else if ((lead & 0xF0) == 0xE0) expected = 3;
            else if ((lead & 0xF8) == 0xF0) expected = 4;
            if (cont + 1 < expected) {
                cleaned.resize(len - 1 - cont);
            }
        }
    }
    return cleaned;
}

jstring to_java_utf8(JNIEnv* e, const std::string& text) {
    auto bytes = e->NewByteArray(static_cast<jsize>(text.size()));
    if (!bytes) return nullptr;
    if (!text.empty()) {
        e->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte*>(text.data()));
    }
    auto cls = e->FindClass("java/lang/String");
    auto ctor = e->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
    auto utf8 = e->NewStringUTF("UTF-8");
    auto res = static_cast<jstring>(e->NewObject(cls, ctor, bytes, utf8));
    e->DeleteLocalRef(bytes);
    e->DeleteLocalRef(utf8);
    e->DeleteLocalRef(cls);
    return res;
}

jstring run_token_generation_loop(
    JNIEnv* e,
    jobject self,
    ModelSession* session,
    const llama_vocab* vocab,
    int start_pos,
    int safe_max_tokens,
    bool record_kv_tokens
) {
    auto sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    auto* sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_min_p(0.05f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_penalties(64, 1.08f, 0.0f, 0.0f));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.68f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(static_cast<uint32_t>(std::time(nullptr) ^ 0x5A17)));

    auto self_cls = e->GetObjectClass(self);
    auto cancel_mid = e->GetMethodID(self_cls, "isCancelled", "()Z");
    auto progress_mid = e->GetMethodID(self_cls, "publishProgress", "([B)V");
    e->DeleteLocalRef(self_cls);
    if (!cancel_mid || !progress_mid) {
        llama_sampler_free(sampler);
        return nullptr;
    }

    llama_batch single_batch = llama_batch_init(1, 0, 1);
    std::string raw_out;
    raw_out.reserve(512);
    std::string last_published;
    int cur_pos = start_pos;
    bool ok = true;

    for (int step = 0; step < safe_max_tokens; step++) {
        if (session->abort_flag.load(std::memory_order_relaxed) ||
            e->CallBooleanMethod(self, cancel_mid) ||
            e->ExceptionCheck()) {
            session->abort_flag.store(true, std::memory_order_relaxed);
            break;
        }
        if (cur_pos >= session->n_ctx - 2) break;

        llama_token tok = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        llama_sampler_accept(sampler, tok);

        char piece[512];
        int len = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, true);
        if (len > 0) {
            raw_out.append(piece, len);
        }

        bool hit_stop = false;
        std::string visible = strip_think_and_stops(raw_out, &hit_stop);
        if (hit_stop) {
            raw_out = visible;
            break;
        }

        const bool has_punct = (len > 0) &&
            (std::memchr(piece, '.', len) || std::memchr(piece, '!', len) ||
             std::memchr(piece, '?', len) || std::memchr(piece, ',', len) ||
             std::memchr(piece, '\n', len));
        if (!visible.empty() && visible != last_published && (step < 4 || has_punct || (step % 2 == 1))) {
            auto partial = e->NewByteArray(static_cast<jsize>(visible.size()));
            if (!partial) { ok = false; break; }
            e->SetByteArrayRegion(partial, 0, static_cast<jsize>(visible.size()), reinterpret_cast<const jbyte*>(visible.data()));
            e->CallVoidMethod(self, progress_mid, partial);
            e->DeleteLocalRef(partial);
            if (e->ExceptionCheck()) { ok = false; break; }
            last_published = visible;
        }

        single_batch.n_tokens = 1;
        single_batch.token[0] = tok;
        single_batch.pos[0] = cur_pos;
        single_batch.n_seq_id[0] = 1;
        single_batch.seq_id[0][0] = 0;
        single_batch.logits[0] = 1;

        if (llama_decode(session->ctx, single_batch) != 0) {
            if (!session->abort_flag.load(std::memory_order_relaxed)) ok = false;
            break;
        }
        if (record_kv_tokens) {
            session->kv_tokens.push_back(tok);
        }
        cur_pos++;
    }

    llama_batch_free(single_batch);
    llama_sampler_free(sampler);

    if (e->ExceptionCheck()) return nullptr;
    if (!ok) {
        fail(e, "Inferență GGUF întreruptă");
        return nullptr;
    }

    bool ignored_stop = false;
    std::string final_text = strip_think_and_stops(raw_out, &ignored_stop);
    return to_java_utf8(e, final_text);
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL Java_com_xilon_jarvis_NativeModel_queryHardwareBackend(JNIEnv* e, jobject) {
    std::call_once(g_backend_init, [] { llama_backend_init(); });
    std::string info;
#if defined(GGML_USE_VULKAN)
    info = "Vulkan GPU Offload + ARMv8-A NEON";
#elif defined(__aarch64__)
    info = "CPU ARMv8-A NEON + Q8_0 FlashAttn";
#else
    info = "CPU x86_64 Release + Q8_0 FlashAttn";
#endif
    return to_java_utf8(e, info);
}

extern "C" JNIEXPORT jlong JNICALL Java_com_xilon_jarvis_NativeModel_openModel(JNIEnv* e, jobject, jstring path, jint gpuLayers) {
    std::call_once(g_backend_init, [] { llama_backend_init(); });
    const char* p = e->GetStringUTFChars(path, nullptr);
    if (!p) return 0;

    auto params = llama_model_default_params();
#if defined(GGML_USE_VULKAN)
    params.n_gpu_layers = std::clamp<int>(gpuLayers, 0, 99);
#else
    (void)gpuLayers;
    params.n_gpu_layers = 0;
#endif
    params.use_mmap = true;
    params.use_mlock = false;

    auto* model = llama_model_load_from_file(p, params);
    e->ReleaseStringUTFChars(path, p);
    if (!model) return 0;

    auto* session = new ModelSession();
    session->model = model;
    session->n_gpu_layers = params.n_gpu_layers;
    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_xilon_jarvis_NativeModel_loadProjectorNative(JNIEnv* e, jobject, jlong h, jstring mmprojPath) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (!session || !session->model) return JNI_FALSE;

    if (session->clip != nullptr) {
        clip_free(session->clip);
        session->clip = nullptr;
    }

    const char* p = e->GetStringUTFChars(mmprojPath, nullptr);
    if (!p) return JNI_FALSE;

    clip_context_params cparams{};
#if defined(GGML_USE_VULKAN)
    cparams.use_gpu = (session->n_gpu_layers > 0);
#else
    cparams.use_gpu = false;
#endif
    cparams.verbosity = 0;

    clip_ctx* ctx_clip = clip_init(p, cparams);
    e->ReleaseStringUTFChars(mmprojPath, p);
    if (!ctx_clip) return JNI_FALSE;

    session->clip = ctx_clip;
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL Java_com_xilon_jarvis_NativeModel_unloadProjectorNative(JNIEnv*, jobject, jlong h) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (!session) return;
    if (session->clip != nullptr) {
        clip_free(session->clip);
        session->clip = nullptr;
    }
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_xilon_jarvis_NativeModel_hasProjectorNative(JNIEnv*, jobject, jlong h) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    return (session && session->clip != nullptr) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL Java_com_xilon_jarvis_NativeModel_abortModel(JNIEnv*, jobject, jlong h) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (session) {
        session->abort_flag.store(true, std::memory_order_relaxed);
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_xilon_jarvis_NativeModel_freeModel(JNIEnv*, jobject, jlong h) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (!session) return;
    if (session->clip) clip_free(session->clip);
    if (session->ctx) llama_free(session->ctx);
    if (session->model) llama_model_free(session->model);
    delete session;
}

extern "C" JNIEXPORT void JNICALL Java_com_xilon_jarvis_NativeModel_warmUpModel(
    JNIEnv* e,
    jobject,
    jlong h,
    jbyteArray systemPromptBytes,
    jint decodeThreads,
    jint batchThreads,
    jint context
) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (!session || !session->model) return;
    session->abort_flag.store(false, std::memory_order_relaxed);

    if (!ensure_context(session, context, decodeThreads, batchThreads)) return;

    std::string sys_prompt;
    if (systemPromptBytes != nullptr) {
        const jsize len = e->GetArrayLength(systemPromptBytes);
        if (len > 0) {
            sys_prompt.resize(len);
            e->GetByteArrayRegion(systemPromptBytes, 0, len, reinterpret_cast<jbyte*>(sys_prompt.data()));
        }
    }
    if (sys_prompt.empty()) return;

    const auto* vocab = llama_model_get_vocab(session->model);
    std::vector<std::string> roles = {"system"};
    std::vector<std::string> bodies = {sys_prompt};
    std::string formatted = format_conversation(session->model, roles, bodies, false);
    auto tokens = tokenize_text(vocab, formatted);
    if (tokens.empty() || static_cast<int>(tokens.size()) >= session->n_ctx - 64) return;

    llama_kv_self_clear(session->ctx);
    session->kv_tokens.clear();
    if (decode_slice(session, tokens.data(), static_cast<int>(tokens.size()), 0, false)) {
        session->kv_tokens = std::move(tokens);
    }
}

extern "C" JNIEXPORT jstring JNICALL Java_com_xilon_jarvis_NativeModel_infer(
    JNIEnv* e,
    jobject self,
    jlong h,
    jobjectArray rolesArr,
    jobjectArray messagesArr,
    jint decodeThreads,
    jint batchThreads,
    jint context,
    jint maxTokens
) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (!session || !session->model) {
        fail(e, "Model GGUF neîncărcat");
        return nullptr;
    }
    session->abort_flag.store(false, std::memory_order_relaxed);

    const auto* vocab = llama_model_get_vocab(session->model);
    const int count = e->GetArrayLength(messagesArr);
    if (count < 1 || count != e->GetArrayLength(rolesArr)) {
        fail(e, "Conversație invalidă");
        return nullptr;
    }

    std::vector<std::string> roles(count), bodies(count);
    for (int i = 0; i < count; i++) {
        auto r = static_cast<jstring>(e->GetObjectArrayElement(rolesArr, i));
        auto a = static_cast<jbyteArray>(e->GetObjectArrayElement(messagesArr, i));
        const char* rp = e->GetStringUTFChars(r, nullptr);
        if (!rp) return nullptr;
        roles[i] = rp;
        e->ReleaseStringUTFChars(r, rp);
        bodies[i].resize(e->GetArrayLength(a));
        if (!bodies[i].empty()) {
            e->GetByteArrayRegion(a, 0, static_cast<jsize>(bodies[i].size()), reinterpret_cast<jbyte*>(bodies[i].data()));
        }
        e->DeleteLocalRef(r);
        e->DeleteLocalRef(a);
    }

    if (!ensure_context(session, context, decodeThreads, batchThreads)) {
        fail(e, "Alocare context GGUF eșuată (memorie RAM insuficientă)");
        return nullptr;
    }

    const int safe_max_tokens = std::clamp<int>(maxTokens, 24, std::max(32, session->n_ctx / 2));
    const int prompt_budget = session->n_ctx - safe_max_tokens - 8;
    std::vector<llama_token> tokens;
    while (true) {
        std::string formatted = format_conversation(session->model, roles, bodies, true);
        tokens = tokenize_text(vocab, formatted);
        if (static_cast<int>(tokens.size()) <= prompt_budget) break;
        size_t drop_idx = (roles.size() > 1 && roles[0] == "system") ? 1 : 0;
        if (roles.size() > drop_idx + 1) {
            roles.erase(roles.begin() + static_cast<long>(drop_idx));
            bodies.erase(bodies.begin() + static_cast<long>(drop_idx));
        } else {
            if (static_cast<int>(tokens.size()) > prompt_budget && prompt_budget > 8) {
                tokens.resize(prompt_budget);
            }
            break;
        }
    }

    if (tokens.empty()) {
        fail(e, "Tokenizare prompt eșuată");
        return nullptr;
    }

    // Incremental KV-cache prefix reuse: keep all matching leading tokens already evaluated!
    size_t common = 0;
    const size_t max_common = std::min(session->kv_tokens.size(), tokens.size());
    while (common < max_common && session->kv_tokens[common] == tokens[common]) {
        common++;
    }
    if (common == tokens.size() && common > 0) {
        common--;
    }

    if (common < session->kv_tokens.size()) {
        const bool removed = llama_kv_self_seq_rm(session->ctx, 0, static_cast<llama_pos>(common), -1);
        if (!removed) {
            llama_kv_self_clear(session->ctx);
            common = 0;
        }
        session->kv_tokens.resize(common);
    }

    const int new_count = static_cast<int>(tokens.size() - common);
    bool prefill_ok = decode_slice(
        session,
        tokens.data() + common,
        new_count,
        static_cast<int>(common),
        true
    );
    if (!prefill_ok && !session->abort_flag.load(std::memory_order_relaxed)) {
        llama_kv_self_clear(session->ctx);
        session->kv_tokens.clear();
        prefill_ok = decode_slice(session, tokens.data(), static_cast<int>(tokens.size()), 0, true);
    }
    if (!prefill_ok) {
        if (session->abort_flag.load(std::memory_order_relaxed)) {
            return to_java_utf8(e, "");
        }
        fail(e, "Prefill GGUF eșuat");
        return nullptr;
    }
    session->kv_tokens = tokens;

    return run_token_generation_loop(
        e,
        self,
        session,
        vocab,
        static_cast<int>(session->kv_tokens.size()),
        safe_max_tokens,
        true
    );
}

extern "C" JNIEXPORT jstring JNICALL Java_com_xilon_jarvis_NativeModel_inferVision(
    JNIEnv* e,
    jobject self,
    jlong h,
    jbyteArray imageBytes,
    jbyteArray systemPromptBytes,
    jbyteArray userPromptBytes,
    jint decodeThreads,
    jint batchThreads,
    jint context,
    jint maxTokens
) {
    auto* session = reinterpret_cast<ModelSession*>(h);
    if (!session || !session->model) {
        fail(e, "Model GGUF neîncărcat");
        return nullptr;
    }
    if (!session->clip) {
        fail(e, "Proiectorul Vision (mmproj) nu este încărcat. Instalează SmolVLM sau importă mmproj.");
        return nullptr;
    }
    session->abort_flag.store(false, std::memory_order_relaxed);

    // Vision tokens require ample context window (minimum 2048)
    const int vlm_ctx = std::max<int>(context, 2048);
    if (!ensure_context(session, vlm_ctx, decodeThreads, batchThreads)) {
        fail(e, "Alocare context Vision eșuată (RAM insuficient)");
        return nullptr;
    }

    if (!llava_validate_embed_size(session->ctx, session->clip)) {
        fail(e, "Fișierul mmproj nu se potrivește cu modelul GGUF activ.");
        return nullptr;
    }

    const jsize img_len = e->GetArrayLength(imageBytes);
    if (img_len <= 0) {
        fail(e, "Imagine goală");
        return nullptr;
    }
    std::vector<unsigned char> img_buf(img_len);
    e->GetByteArrayRegion(imageBytes, 0, img_len, reinterpret_cast<jbyte*>(img_buf.data()));

    std::string sys_text;
    if (systemPromptBytes != nullptr && e->GetArrayLength(systemPromptBytes) > 0) {
        sys_text.resize(e->GetArrayLength(systemPromptBytes));
        e->GetByteArrayRegion(systemPromptBytes, 0, static_cast<jsize>(sys_text.size()), reinterpret_cast<jbyte*>(sys_text.data()));
    }
    std::string user_text;
    if (userPromptBytes != nullptr && e->GetArrayLength(userPromptBytes) > 0) {
        user_text.resize(e->GetArrayLength(userPromptBytes));
        e->GetByteArrayRegion(userPromptBytes, 0, static_cast<jsize>(user_text.size()), reinterpret_cast<jbyte*>(user_text.data()));
    }
    if (user_text.empty()) {
        user_text = "Descrie ce vezi în această imagine clar și concis, în limba română.";
    }

    // Encode image through native CLIP/SigLIP vision tower
    const int vision_threads = std::clamp<int>(batchThreads, 2, 6);
    llava_image_embed* embed = llava_image_embed_make_with_bytes(
        session->clip,
        vision_threads,
        img_buf.data(),
        static_cast<int>(img_buf.size())
    );
    if (!embed) {
        fail(e, "Procesarea imaginii în encoderul Vision a eșuat.");
        return nullptr;
    }

    const auto* vocab = llama_model_get_vocab(session->model);
    const std::string kMarker = "<__XILON_IMAGE__>";
    std::vector<std::string> roles;
    std::vector<std::string> bodies;
    if (!sys_text.empty()) {
        roles.push_back("system");
        bodies.push_back(sys_text);
    }
    roles.push_back("user");
    bodies.push_back(kMarker + "\n" + user_text);

    std::string formatted = format_conversation(session->model, roles, bodies, true);
    const size_t marker_pos = formatted.find(kMarker);
    std::string prefix = (marker_pos != std::string::npos) ? formatted.substr(0, marker_pos) : "";
    std::string suffix = (marker_pos != std::string::npos) ? formatted.substr(marker_pos + kMarker.size()) : formatted;

    auto prefix_tokens = prefix.empty() ? std::vector<llama_token>{} : tokenize_text(vocab, prefix, true);
    auto suffix_tokens = tokenize_text(vocab, suffix, prefix_tokens.empty());

    const int safe_max_tokens = std::clamp<int>(maxTokens, 32, std::max(64, session->n_ctx / 3));
    const int needed = static_cast<int>(prefix_tokens.size()) + embed->n_image_pos + static_cast<int>(suffix_tokens.size()) + 16;
    if (needed >= session->n_ctx) {
        llava_image_embed_free(embed);
        fail(e, "Imaginea depășește fereastra de context disponibilă.");
        return nullptr;
    }

    // Fresh KV cache for multimodal pass
    llama_kv_self_clear(session->ctx);
    session->kv_tokens.clear();

    int n_past = 0;
    bool ok = true;
    if (!prefix_tokens.empty()) {
        ok = decode_slice(session, prefix_tokens.data(), static_cast<int>(prefix_tokens.size()), n_past, false);
        n_past += static_cast<int>(prefix_tokens.size());
    }
    if (ok) {
        ok = llava_eval_image_embed(session->ctx, embed, session->n_batch, &n_past);
    }
    llava_image_embed_free(embed);

    if (ok && !suffix_tokens.empty()) {
        ok = decode_slice(session, suffix_tokens.data(), static_cast<int>(suffix_tokens.size()), n_past, true);
        n_past += static_cast<int>(suffix_tokens.size());
    }

    if (!ok) {
        if (session->abort_flag.load(std::memory_order_relaxed)) {
            return to_java_utf8(e, "");
        }
        fail(e, "Evaluarea imaginii în modelul VLM a eșuat.");
        return nullptr;
    }

    return run_token_generation_loop(
        e,
        self,
        session,
        vocab,
        n_past,
        safe_max_tokens,
        false
    );
}
