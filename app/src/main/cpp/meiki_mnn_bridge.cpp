#include <jni.h>
#include <MNN/Interpreter.hpp>
#include <MNN/Tensor.hpp>

#include <cstdint>
#include <cstring>
#include <memory>
#include <sstream>
#include <string>
#include <vector>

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
        const auto type = entry.second->getType();
        out << "{\"name\":\"" << escapeJson(entry.first) << "\",\"shape\":[";
        const auto shape = entry.second->shape();
        for (size_t i = 0; i < shape.size(); ++i) {
            if (i) out << ",";
            out << shape[i];
        }
        out << "],\"type_code\":" << static_cast<int>(type.code)
            << ",\"type_bits\":" << static_cast<int>(type.bits) << "}";

    }
    out << "]";
    return out.str();
}

std::string inspectModel(const char* path) {
    if (path == nullptr || path[0] == '\0') return "{\"ok\":false,\"error\":\"empty_model_path\"}";
    std::shared_ptr<MNN::Interpreter> interpreter(MNN::Interpreter::createFromFile(path), MNN::Interpreter::destroy);
    if (!interpreter) return "{\"ok\":false,\"error\":\"mnn_model_load_failed\"}";

    MNN::BackendConfig backend;
    backend.precision = MNN::BackendConfig::Precision_High;
    MNN::ScheduleConfig schedule;
    schedule.type = MNN_FORWARD_CPU;
    schedule.backupType = MNN_FORWARD_CPU;
    schedule.numThread = 2;
    schedule.backendConfig = &backend;
    MNN::Session* session = interpreter->createSession(schedule);
    if (session == nullptr) return "{\"ok\":false,\"error\":\"mnn_session_create_failed\"}";

    const auto& inputs = interpreter->getSessionInputAll(session);
    const auto& outputs = interpreter->getSessionOutputAll(session);
    std::ostringstream out;
    out << "{\"ok\":true,\"runtime\":\"MNN " << MNN::getVersion()
        << "\",\"precision\":\"high\",\"backend\":\"cpu\",\"inputs\":"
        << describeTensors(inputs) << ",\"outputs\":" << describeTensors(outputs) << "}";
    interpreter->releaseSession(session);
    return out.str();
}

std::string inferModel(const char* path, const std::vector<float>& image, const jint* sizes) {
    if (path == nullptr || path[0] == '\0') return "{\"ok\":false,\"error\":\"empty_model_path\"}";
    std::shared_ptr<MNN::Interpreter> interpreter(MNN::Interpreter::createFromFile(path), MNN::Interpreter::destroy);
    if (!interpreter) return "{\"ok\":false,\"error\":\"mnn_model_load_failed\"}";

    MNN::BackendConfig backend;
    backend.precision = MNN::BackendConfig::Precision_High;
    MNN::ScheduleConfig schedule;
    schedule.type = MNN_FORWARD_CPU;
    schedule.backupType = MNN_FORWARD_CPU;
    schedule.numThread = 2;
    schedule.backendConfig = &backend;
    MNN::Session* session = interpreter->createSession(schedule);
    if (session == nullptr) return "{\"ok\":false,\"error\":\"mnn_session_create_failed\"}";

    auto* imageInput = interpreter->getSessionInput(session, "images");
    auto* sizeInput = interpreter->getSessionInput(session, "orig_target_sizes");
    if (imageInput == nullptr || sizeInput == nullptr) {
        interpreter->releaseSession(session);
        return "{\"ok\":false,\"error\":\"required_input_tensor_missing\"}";
    }

    MNN::Tensor imageHost(imageInput, MNN::Tensor::CAFFE);
    if (imageHost.elementSize() != image.size()) {
        interpreter->releaseSession(session);
        return "{\"ok\":false,\"error\":\"image_tensor_element_count_mismatch\"}";
    }
    std::memcpy(imageHost.host<float>(), image.data(), image.size() * sizeof(float));
    imageInput->copyFromHostTensor(&imageHost);

    MNN::Tensor sizeHost(sizeInput, MNN::Tensor::CAFFE);
    if (sizeHost.elementSize() != 2) {
        interpreter->releaseSession(session);
        return "{\"ok\":false,\"error\":\"orig_target_sizes_element_count_mismatch\"}";
    }
    auto* sizeData = sizeHost.host<int32_t>();
    sizeData[0] = static_cast<int32_t>(sizes[0]);
    sizeData[1] = static_cast<int32_t>(sizes[1]);
    sizeInput->copyFromHostTensor(&sizeHost);

    const auto status = interpreter->runSession(session);
    if (status != MNN::NO_ERROR) {
        interpreter->releaseSession(session);
        return "{\"ok\":false,\"error\":\"mnn_run_session_failed\"}";
    }

    const auto& outputs = interpreter->getSessionOutputAll(session);
    std::ostringstream out;
    out << "{\"ok\":true,\"runtime\":\"MNN " << MNN::getVersion() << "\",\"outputs\":{";
    bool firstOutput = true;
    for (const auto& entry : outputs) {
        if (!firstOutput) out << ",";
        firstOutput = false;
        out << "\"" << escapeJson(entry.first) << "\":[";
        MNN::Tensor host(entry.second, MNN::Tensor::CAFFE);
        entry.second->copyToHostTensor(&host);
        const auto count = host.elementSize();
        const auto type = host.getType();
        if (type.code == 0 && type.bits == 64) {
            const auto* values = host.host<int64_t>();
            for (size_t i = 0; i < count; ++i) { if (i) out << ","; out << values[i]; }
        } else if ((type.code == 0 || type.code == 1) && type.bits == 32) {
            const auto* values = host.host<int32_t>();
            for (size_t i = 0; i < count; ++i) { if (i) out << ","; out << values[i]; }
        } else if (type.code == 2 && type.bits == 32) {
            const auto* values = host.host<float>();
            for (size_t i = 0; i < count; ++i) { if (i) out << ","; out << values[i]; }
        } else {
            interpreter->releaseSession(session);
            return "{\\\"ok\\\":false,\\\"error\\\":\\\"unsupported_output_tensor_type\\\"}";
        }
        out << "]";
    }
    out << "}}";
    interpreter->releaseSession(session);
    return out.str();
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_sebinis2011_chaldeatranslator_MeikiMnnRuntime_nativeInspectModel(
    JNIEnv* env, jobject /* thiz */, jstring modelPath
) {
    if (modelPath == nullptr) return env->NewStringUTF("{\"ok\":false,\"error\":\"null_model_path\"}");
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    if (path == nullptr) return env->NewStringUTF("{\"ok\":false,\"error\":\"jni_path_conversion_failed\"}");
    const std::string result = inspectModel(path);
    env->ReleaseStringUTFChars(modelPath, path);
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_sebinis2011_chaldeatranslator_MeikiMnnRuntime_nativeInferModel(
    JNIEnv* env, jobject /* thiz */, jstring modelPath, jfloatArray imageArray, jintArray sizesArray
) {
    if (modelPath == nullptr || imageArray == nullptr || sizesArray == nullptr) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"null_inference_argument\"}");
    }
    const jsize sizeCount = env->GetArrayLength(sizesArray);
    if (sizeCount != 2) return env->NewStringUTF("{\"ok\":false,\"error\":\"orig_target_sizes_must_have_two_values\"}");
    const jsize imageCount = env->GetArrayLength(imageArray);
    std::vector<float> image(static_cast<size_t>(imageCount));
    jint sizes[2] = {0, 0};
    env->GetFloatArrayRegion(imageArray, 0, imageCount, image.data());
    env->GetIntArrayRegion(sizesArray, 0, 2, sizes);
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    if (path == nullptr) return env->NewStringUTF("{\"ok\":false,\"error\":\"jni_path_conversion_failed\"}");
    const std::string result = inferModel(path, image, sizes);
    env->ReleaseStringUTFChars(modelPath, path);
    return env->NewStringUTF(result.c_str());
}
