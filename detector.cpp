#include <algorithm>
#include <memory>
#include <string>
#include <cstring>
#include <sstream>
#include <cstdio>
#include <vector>
extern "C" {
struct Model;
struct Recognizer;
Model* vosk_model_new(const char*);
void vosk_model_free(Model*);
int vosk_model_find_word(Model*, const char*);
Recognizer* vosk_recognizer_new_grm(Model*, float, const char*);
void vosk_recognizer_free(Recognizer*);
int vosk_recognizer_accept_waveform_s(Recognizer*, const short*, int);
const char* vosk_recognizer_result(Recognizer*);
const char* vosk_recognizer_partial_result(Recognizer*);
const char* vosk_recognizer_final_result(Recognizer*);
void vosk_recognizer_reset(Recognizer*);
void vosk_recognizer_set_endpointer_mode(Recognizer*, int);
void vosk_recognizer_set_endpointer_delays(Recognizer*, float, float, float);
void vosk_set_log_level(int);
}

class Detector {
    std::unique_ptr<Model, decltype(&vosk_model_free)> model{nullptr, vosk_model_free};
    using Speech = std::unique_ptr<Recognizer, decltype(&vosk_recognizer_free)>;
    Speech rec{nullptr, vosk_recognizer_free};
    Speech apps{nullptr, vosk_recognizer_free};
    std::vector<std::string> names;
    int remaining = 0;
    std::string phrase;
    int muted = 0;
    int elapsed = 0;
    bool known(const std::string& word) { return vosk_model_find_word(model.get(), word.c_str()) >= 0; }
    // Spell one label word with dictionary words, such as ChatGPT, WhatsApp or VLC.
    std::string spell(const std::string& word) {
        std::string lower, camel, best;
        bool upper = true, parts = true;
        for (char c : word) {
            bool capital = c >= 'A' && c <= 'Z';
            char small = capital ? c + 32 : c;
            if (capital && !camel.empty()) camel += ' ';
            lower += small;
            camel += small;
            upper &= capital;
        }
        if (known(lower)) return lower;
        std::istringstream split(camel);
        for (std::string part; split >> part;) parts &= known(part);
        // Spell out short acronyms, but not a longer name in capitals.
        if (parts && (!upper || lower.size() < 5)) return camel;
        // Prefer the most balanced pair to avoid splits such as "s potify".
        for (size_t i = 3, shorter = 0; i + 3 <= lower.size(); ++i) {
            size_t size = std::min(i, lower.size() - i);
            if (size > shorter && known(lower.substr(0, i)) && known(lower.substr(i))) {
                best = lower.substr(0, i) + ' ' + lower.substr(i);
                shorter = size;
            }
        }
        return best;
    }
public:
    std::string speakable(const char* label) {
        static const char* digits[] = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"};
        std::string result, word;
        for (const char* p = label;; ++p) {
            char c = *p;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c == '\'' && !word.empty())) {
                word += c;
                continue;
            }
            std::string spoken;
            if (!word.empty() && (spoken = spell(word)).empty()) return "";
            word.clear();
            if (!spoken.empty()) result += (result.empty() ? "" : " ") + spoken;
            if (c >= '0' && c <= '9') result += (result.empty() ? "" : " ") + std::string(digits[c - '0']);
            if (c & 0x80) return "";
            if (!c) return result;
        }
    }
    // Listen for one app name for up to eight seconds.
    bool choose(const std::vector<std::string>& labels) {
        names.clear();
        std::string grammar = "[\"[unk]\",\"open\",\"launch\"";
        for (auto& label : labels) {
            names.push_back(speakable(label.c_str()));
            if (!names.back().empty()) grammar += ",\"" + names.back() + '"';
        }
        apps.reset(vosk_recognizer_new_grm(model.get(), 16000, (grammar + ']').c_str()));
        if (!apps) return false;
        vosk_recognizer_set_endpointer_delays(apps.get(), 9, 0.6f, 9);
        remaining = 8 * 16000;
        return true;
    }
    bool choosing() const { return !!apps; }
    // Return the longest name heard, or -1. Choosing ends on a match or timeout.
    int choice(const short* pcm, int count) {
        int end = vosk_recognizer_accept_waveform_s(apps.get(), pcm, count);
        remaining -= count;
        if (end == 0 && remaining > 0) return -1;
        const char* colon = end < 0 ? nullptr : strchr(end ? vosk_recognizer_result(apps.get()) :
                                                         vosk_recognizer_final_result(apps.get()), ':');
        const char* start = colon ? strchr(colon, '"') : nullptr;
        const char* stop = start ? strchr(start + 1, '"') : nullptr;
        std::string heard = stop ? ' ' + std::string(start + 1, stop) + ' ' : "";
        int found = -1;
        for (size_t i = 0; i < names.size(); ++i)
            if (!names[i].empty() && heard.find(' ' + names[i] + ' ') != std::string::npos &&
                (found < 0 || names[i].size() > names[found].size())) found = i;
        if (found >= 0 || end < 0 || remaining <= 0) apps.reset();
        return found;
    }
    std::string init(const char* dir, const char* input) {
        vosk_set_log_level(-1);
        model.reset(vosk_model_new(dir));
        if (!model) return "Could not load the English model.";
        std::istringstream words(input);
        std::string word;
        while (words >> word) {
            if (word.find_first_not_of("abcdefghijklmnopqrstuvwxyz'") != std::string::npos ||
                vosk_model_find_word(model.get(), word.c_str()) < 0)
                return "Unknown English word. Replace “" + word + "”.";
            if (!phrase.empty()) phrase += ' ';
            phrase += word;
        }
        if (phrase.empty()) return "Enter a wake phrase.";
        std::string grammar = "[\"" + phrase + "\",\"[unk]\",\"the be to of and a in that have i it for not on with he as you do at this but his by from they we say her she or an will my one all would there their what so up out if about who get which go me when make can like time no just him know take people into year your good some could them see other than then now look only come its over think also back after use two how our work first well way even new want because any these give day most yes hello okay google alexa\"]";

        rec.reset(vosk_recognizer_new_grm(model.get(), 16000, grammar.c_str()));
        return rec ? "" : "Cannot start recognizer.";
    }
    void dictating(bool enabled) {
        vosk_recognizer_reset(rec.get());
        muted = elapsed = 0;
        // Keep Vosk's no-speech and max-duration endpoints beyond our own timeout.
        if (enabled) vosk_recognizer_set_endpointer_delays(rec.get(), 70, 1.1f, 70);
        else vosk_recognizer_set_endpointer_mode(rec.get(), 0);
    }
    int endpoint(const short* pcm, int count) {
        // Android may zero a background recorder when the foreground app takes
        // the mic. Losing audio is not evidence that the speaker finished.
        for (int i = 0; i < count; ++i) {
            muted = pcm[i] == 0 ? muted + 1 : 0;
            if (muted >= 4800) return -1;
        }
        elapsed += count;
        if (elapsed >= 60 * 16000) return -1;
        int end = vosk_recognizer_accept_waveform_s(rec.get(), pcm, count);
        if (end <= 0) return end;
        const char* colon = strchr(vosk_recognizer_result(rec.get()), ':');
        const char* text = colon ? strchr(colon, '"') : nullptr;
        return text && text[1] && text[1] != '"' ? 1 : 0;
    }
    int feed(const short* pcm, int count) {
        int end = vosk_recognizer_accept_waveform_s(rec.get(), pcm, count);
        if (end < 0) return -1;
        const char* json = end ? vosk_recognizer_result(rec.get()) :
                                 vosk_recognizer_partial_result(rec.get());
        // Vosk returns a single plain text or partial field with this grammar.
        const char* colon = strchr(json, ':');
        const char* start = colon ? strchr(colon, '"') : nullptr;
        if (!start) return 0;
        for (auto p = start + 1; (p = strstr(p, phrase.c_str())); ++p) {
            char after = p[phrase.size()];
            if ((p[-1] == '"' || p[-1] == ' ') && (after == '"' || after == ' ')) {
                vosk_recognizer_reset(rec.get());
                return 1;
            }
        }
        return 0;
    }
};
#ifdef TEST
int main(int argc, char** argv) {
    if (argc < 4) return 2;
    std::vector<std::string> labels(argv + std::min(argc, 5), argv + argc);
    Detector d;
    auto error = d.init(argv[1], argv[2]);
    if (!error.empty()) { puts(error.c_str()); return 2; }
    if (argc > 5) {
        for (auto& label : labels) printf("%s = %s\n", label.c_str(), d.speakable(label.c_str()).c_str());
        if (!d.choose(labels)) return 2;
    }
    FILE* file = fopen(argv[3], "rb");
    if (!file) return 2;
    short samples[1600];
    int hits = 0;
    if (argc == 5) d.dictating(true);
    while (auto n = fread(samples, 2, 1600, file)) {
        if (argc > 5) {
            int app = d.choice(samples, n);
            if (app >= 0) printf("chose %s\n", labels[app].c_str());
            if (!d.choosing()) break;
            continue;
        }
        if (argc == 5) {
            int status = d.endpoint(samples, n);
            if (status) { hits = status > 0; break; }
            continue;
        }
        int status = d.feed(samples, n);
        if (status < 0) { fclose(file); return 2; }
        hits += status;
    }
    fclose(file);
    printf("%d hits\n", hits);
}
#else
#include <jni.h>
#include <aaudio/AAudio.h>
#include <android/api-level.h>
extern "C" JNIEXPORT jstring JNICALL
Java_me_vanillawake_Listener_listen(JNIEnv* env, jobject self, jstring dir, jstring input, jboolean launcher) {
    auto cls = env->GetObjectClass(self);
    auto active = env->GetMethodID(cls, "active", "()Z");
    auto ready = env->GetMethodID(cls, "ready", "()V");
    auto trigger = env->GetMethodID(cls, "trigger", "()[Ljava/lang/String;");
    auto openApp = env->GetMethodID(cls, "openApp", "(I)V");
    auto turnField = env->GetFieldID(cls, "geminiTurn", "J");
    auto finish = env->GetMethodID(cls, "finishGemini", "(JZ)V");
    Detector detector;
    auto path = env->GetStringUTFChars(dir, nullptr);
    auto phrase = env->GetStringUTFChars(input, nullptr);
    auto error = detector.init(path, phrase);
    env->ReleaseStringUTFChars(input, phrase);
    env->ReleaseStringUTFChars(dir, path);
    if (!error.empty()) return env->NewStringUTF(error.c_str());
    const bool shared = android_get_device_api_level() >= 29;
    int skip = 0;
    while (env->CallBooleanMethod(self, active)) {
        AAudioStreamBuilder* builder = nullptr;
        if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK)
            return env->NewStringUTF("Audio unavailable.");
        AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_INPUT);
        AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
        AAudioStreamBuilder_setChannelCount(builder, 1);
        AAudioStreamBuilder_setSampleRate(builder, 16000);
        AAudioStream* stream = nullptr;
        auto result = AAudioStreamBuilder_openStream(builder, &stream);
        AAudioStreamBuilder_delete(builder);
        if (result != AAUDIO_OK) return env->NewStringUTF("Cannot open microphone. Check permission.");
        std::unique_ptr<AAudioStream, decltype(&AAudioStream_close)> audio(stream, AAudioStream_close);
        if (AAudioStream_requestStart(stream) != AAUDIO_OK)
            return env->NewStringUTF("Cannot start microphone.");
        env->CallVoidMethod(self, ready);
        if (env->ExceptionCheck()) return nullptr;
        short pcm[1600];
        int stalls = 0;
        jlong turn = 0;
        bool finished = false;
        while (env->CallBooleanMethod(self, active)) {
            int n = AAudioStream_read(stream, pcm, 1600, 500000000);
            if (n == AAUDIO_ERROR_DISCONNECTED) break;
            if (!n && ++stalls < 6) continue;
            if (n <= 0) return env->NewStringUTF("Microphone interrupted. Start again.");
            stalls = 0;
            jlong requested = env->GetLongField(self, turnField);
            if (requested != turn) {
                turn = requested;
                detector.dictating(turn != 0);
                finished = false;
                skip = turn ? 0 : 16000;
            }
            if (turn) {
                if (!finished) {
                    int result = detector.endpoint(pcm, n);
                    if (result != 0) {
                        finished = true;
                        env->CallVoidMethod(self, finish, turn, result > 0 ? JNI_TRUE : JNI_FALSE);
                        if (env->ExceptionCheck()) return nullptr;
                    }
                }
                continue;
            }
            if (skip > 0) {
                skip -= n;
                continue;
            }
            if (detector.choosing()) {
                int app = detector.choice(pcm, n);
                if (app >= 0) env->CallVoidMethod(self, openApp, app);
                if (env->ExceptionCheck()) return nullptr;
                if (!detector.choosing()) skip = 16000;
                continue;
            }
            int hit = detector.feed(pcm, n);
            if (hit < 0) return env->NewStringUTF("Recognition failed.");
            if (hit && env->CallBooleanMethod(self, active)) {
                // Android 10+ prioritizes a visible recorder. Closing the stream
                // here lets some Xiaomi ROMs freeze the service before it resumes.
                // A launcher leaves the microphone free, so keep listening for an app name.
                if (!shared && !launcher) audio.reset();
                auto apps = (jobjectArray) env->CallObjectMethod(self, trigger);
                if (env->ExceptionCheck()) return nullptr;
                if (apps) {
                    std::vector<std::string> labels;
                    for (jsize i = 0, count = env->GetArrayLength(apps); i < count; ++i) {
                        auto label = (jstring) env->GetObjectArrayElement(apps, i);
                        auto text = env->GetStringUTFChars(label, nullptr);
                        labels.emplace_back(text);
                        env->ReleaseStringUTFChars(label, text);
                        env->DeleteLocalRef(label);
                    }
                    env->DeleteLocalRef(apps);
                    if (!detector.choose(labels)) return env->NewStringUTF("Cannot listen for app names.");
                    continue;
                }
                if (!shared) break;
                skip = 16000 * 4;
            }
        }
        if (turn) {
            detector.dictating(false);
            env->CallVoidMethod(self, finish, turn, JNI_FALSE);
            if (env->ExceptionCheck()) return nullptr;
        }
    }
    return nullptr;
}
#endif
