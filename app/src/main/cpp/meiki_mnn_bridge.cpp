#include <jni.h>
#include <MNN/Interpreter.hpp>
#include <MNN/Tensor.hpp>

#include <memory>
#include <sstream>
#include <string>

namespace {

std::string escapeJson(const std::string& value) {
    std::string result;
    result.reserve(value.size() + 8);
    for (const char ch : value) {
        switch (ch) {
            case '"': result += "\\\""; break;
            case '\\': result += "\\\\"; break;
            case '\n': result += "\\n"; break;
            case '\r': result += "\\r"; break;
            case '\t': result += "\\t"; break;
            default:
                if (static_cast<unsigned char>(ch) < 0x20) result += ' ';
                else result += ch;
        }
    }
    return result;
}

std::string describeTensors(const std::map<std::string, MNN::Tensor*>& tensors) {
    std::ostringstream out;
    out << "[";
    bool first = true;
    for (const auto& entry : tensors) {
        if (!first) out << ",";
        first = false;
        out << "{\"name\":\"" << escapeJson(entry.first) << "\",\"shape\":[";
        const auto shape = entry.second->shape();
        for (size_t i = 0; i < shape.size(); ++i) {
            if (i) out << ",";
            out << shape[i];
        }
        out << "]}";
    }
    out << "]";
    return out.str();
}

std::string inspectModel(const char* path) {
    if (path == nullptr || path[0] == '\0') {
        return "{\"ok\":false,\"error\":\"empty_model_path\"}";
    }

    std::shared_ptr<MNN::Interpreter> interpreter(
        MNN::Interpreter::createFromFile(path),
        MNN::Interpreter::destroy
    );
    if (!interpreter) {
        return "{\"ok\":false,\"error\":\"mnn_model_load_failed\"}";
    }

    MNN::BackendConfig backend;
    backend.precision = MNN::BackendConfig::Precision_High;
    MNN::ScheduleConfig schedule;
    schedule.type = MNN_FORWARD_CPU;
    schedule.backupType = MNN_FORWARD_CPU;
    schedule.numThread = 2;
    schedule.backendConfig = &backend;

    MNN::Session* session = interpreter->createSession(schedule);
    if (session == nullptr) {
        return "{\"ok\":false,\"error\":\"mnn_session_create_failed\"}";
    }

    const auto& inputs = interpreter->getSessionInputAll(session);
    const auto& outputs = interpreter->getSessionOutputAll(session);
    std::ostringstream out;
    out << "{\"ok\":true,\"runtime\":\"MNN " << MNN::getVersion()
        << "\",\"precision\":\"high\",\"backend\":\"cpu\",\"inputs\":"
        << describeTensors(inputs) << ",\"outputs\":" << describeTensors(outputs) << "}";
    interpreter->releaseSession(session);
    return out.str();
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_sebinis2011_chaldeatranslator_MeikiMnnRuntime_nativeInspectModel(
    JNIEnv* env, jobject /* thiz */, jstring modelPath
) {
    if (modelPath == nullptr) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"null_model_path\"}");
    }
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    if (path == nullptr) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"jni_path_conversion_failed\"}");
    }
    const std::string result = inspectModel(path);
    env->ReleaseStringUTFChars(modelPath, path);
    return env->NewStringUTF(result.c_str());
}
