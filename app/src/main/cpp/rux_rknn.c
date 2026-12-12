// JNI bridge: open one .rknn model with a librknnrt.so chosen by path, run it, read float outputs.
// Input: uint8 NHWC (BGR for YuNet / SFace, as converted with rknn-toolkit 1.4.0, mean 0 std 1).
#include <jni.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "rknn_api.h"

#define TAG "RuxRknn"
#define MAX_OUT 16

typedef int (*init_fn)(rknn_context*, void*, uint32_t, uint32_t, rknn_init_extend*);
typedef int (*destroy_fn)(rknn_context);
typedef int (*query_fn)(rknn_context, rknn_query_cmd, void*, uint32_t);
typedef int (*inputs_set_fn)(rknn_context, uint32_t, rknn_input*);
typedef int (*run_fn)(rknn_context, rknn_run_extend*);
typedef int (*outputs_get_fn)(rknn_context, uint32_t, rknn_output*, rknn_output_extend*);
typedef int (*outputs_release_fn)(rknn_context, uint32_t, rknn_output*);

typedef struct {
    void* lib;
    init_fn init;
    destroy_fn destroy;
    query_fn query;
    inputs_set_fn inputs_set;
    run_fn run;
    outputs_get_fn outputs_get;
    outputs_release_fn outputs_release;
    rknn_context ctx;
    uint32_t n_out;
    uint32_t in_elems;
    char api[128];
    char drv[128];
} Model;

static __thread char last_error[256];

static void fail(const char* msg, int code) {
    snprintf(last_error, sizeof last_error, "%s (%d)", msg, code);
    __android_log_print(ANDROID_LOG_WARN, TAG, "%s", last_error);
}

static void* sym(void* lib, const char* name) {
    void* p = dlsym(lib, name);
    if (!p) fail(name, -100);
    return p;
}

static void close_model(Model* m) {
    if (!m) return;
    if (m->ctx && m->destroy) m->destroy(m->ctx);
    if (m->lib) dlclose(m->lib);
    free(m);
}

JNIEXPORT jlong JNICALL
Java_com_geeui_voice_face_RknnModel_nativeOpen(JNIEnv* env, jclass cls, jstring jlib, jbyteArray jmodel) {
    (void)cls;
    last_error[0] = 0;
    Model* m = calloc(1, sizeof(Model));
    if (!m) { fail("calloc", -1); return 0; }
    const char* path = (*env)->GetStringUTFChars(env, jlib, NULL);
    m->lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!m->lib) {
        snprintf(last_error, sizeof last_error, "dlopen %s: %s", path, dlerror());
        (*env)->ReleaseStringUTFChars(env, jlib, path);
        free(m);
        return 0;
    }
    (*env)->ReleaseStringUTFChars(env, jlib, path);
    m->init = (init_fn)sym(m->lib, "rknn_init");
    m->destroy = (destroy_fn)sym(m->lib, "rknn_destroy");
    m->query = (query_fn)sym(m->lib, "rknn_query");
    m->inputs_set = (inputs_set_fn)sym(m->lib, "rknn_inputs_set");
    m->run = (run_fn)sym(m->lib, "rknn_run");
    m->outputs_get = (outputs_get_fn)sym(m->lib, "rknn_outputs_get");
    m->outputs_release = (outputs_release_fn)sym(m->lib, "rknn_outputs_release");
    if (!m->init || !m->destroy || !m->query || !m->inputs_set || !m->run || !m->outputs_get || !m->outputs_release) {
        close_model(m);
        return 0;
    }
    jsize size = (*env)->GetArrayLength(env, jmodel);
    void* data = malloc((size_t)size);
    if (!data) { fail("malloc model", -1); close_model(m); return 0; }
    (*env)->GetByteArrayRegion(env, jmodel, 0, size, (jbyte*)data);
    int ret = m->init(&m->ctx, data, (uint32_t)size, 0, NULL);
    free(data);
    if (ret != RKNN_SUCC) { m->ctx = 0; fail("rknn_init", ret); close_model(m); return 0; }

    rknn_sdk_version ver;
    memset(&ver, 0, sizeof ver);
    if (m->query(m->ctx, RKNN_QUERY_SDK_VERSION, &ver, sizeof ver) == RKNN_SUCC) {
        snprintf(m->api, sizeof m->api, "%s", ver.api_version);
        snprintf(m->drv, sizeof m->drv, "%s", ver.drv_version);
    }
    rknn_input_output_num io;
    memset(&io, 0, sizeof io);
    ret = m->query(m->ctx, RKNN_QUERY_IN_OUT_NUM, &io, sizeof io);
    if (ret != RKNN_SUCC || io.n_input != 1 || io.n_output == 0 || io.n_output > MAX_OUT) {
        fail("unexpected inputs/outputs", ret);
        close_model(m);
        return 0;
    }
    m->n_out = io.n_output;
    rknn_tensor_attr attr;
    memset(&attr, 0, sizeof attr);
    attr.index = 0;
    ret = m->query(m->ctx, RKNN_QUERY_INPUT_ATTR, &attr, sizeof attr);
    if (ret != RKNN_SUCC) { fail("input attr", ret); close_model(m); return 0; }
    m->in_elems = attr.n_elems;
    __android_log_print(ANDROID_LOG_INFO, TAG, "model ready api=%s drv=%s in=%u out=%u", m->api, m->drv, m->in_elems, m->n_out);
    return (jlong)(intptr_t)m;
}

JNIEXPORT jstring JNICALL
Java_com_geeui_voice_face_RknnModel_nativeVersion(JNIEnv* env, jclass cls, jlong h) {
    (void)cls;
    Model* m = (Model*)(intptr_t)h;
    char buf[300];
    snprintf(buf, sizeof buf, "%s|%s", m ? m->api : "", m ? m->drv : "");
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jint JNICALL
Java_com_geeui_voice_face_RknnModel_nativeInputSize(JNIEnv* env, jclass cls, jlong h) {
    (void)env; (void)cls;
    Model* m = (Model*)(intptr_t)h;
    return m ? (jint)m->in_elems : 0;
}

JNIEXPORT jstring JNICALL
Java_com_geeui_voice_face_RknnModel_nativeLastError(JNIEnv* env, jclass cls) {
    (void)cls;
    return (*env)->NewStringUTF(env, last_error);
}

JNIEXPORT jobjectArray JNICALL
Java_com_geeui_voice_face_RknnModel_nativeRun(JNIEnv* env, jclass cls, jlong h, jbyteArray jin) {
    (void)cls;
    last_error[0] = 0;
    Model* m = (Model*)(intptr_t)h;
    if (!m) { fail("closed model", -7); return NULL; }
    jsize n = (*env)->GetArrayLength(env, jin);
    if ((uint32_t)n != m->in_elems) { fail("input size", n); return NULL; }
    jbyte* in = (*env)->GetByteArrayElements(env, jin, NULL);
    rknn_input input;
    memset(&input, 0, sizeof input);
    input.index = 0;
    input.buf = in;
    input.size = (uint32_t)n;
    input.type = RKNN_TENSOR_UINT8;
    input.fmt = RKNN_TENSOR_NHWC;
    int ret = m->inputs_set(m->ctx, 1, &input);
    if (ret == RKNN_SUCC) ret = m->run(m->ctx, NULL);
    (*env)->ReleaseByteArrayElements(env, jin, in, JNI_ABORT);
    if (ret != RKNN_SUCC) { fail("rknn_run", ret); return NULL; }
    rknn_output out[MAX_OUT];
    memset(out, 0, sizeof out);
    for (uint32_t i = 0; i < m->n_out; i++) { out[i].index = i; out[i].want_float = 1; }
    ret = m->outputs_get(m->ctx, m->n_out, out, NULL);
    if (ret != RKNN_SUCC) { fail("rknn_outputs_get", ret); return NULL; }
    jclass fcls = (*env)->FindClass(env, "[F");
    jobjectArray result = (*env)->NewObjectArray(env, (jsize)m->n_out, fcls, NULL);
    for (uint32_t i = 0; result && i < m->n_out; i++) {
        jsize count = (jsize)(out[i].size / sizeof(float));
        jfloatArray arr = (*env)->NewFloatArray(env, count);
        if (!arr) { result = NULL; break; }
        (*env)->SetFloatArrayRegion(env, arr, 0, count, (const jfloat*)out[i].buf);
        (*env)->SetObjectArrayElement(env, result, (jsize)i, arr);
        (*env)->DeleteLocalRef(env, arr);
    }
    m->outputs_release(m->ctx, m->n_out, out);
    return result;
}

JNIEXPORT void JNICALL
Java_com_geeui_voice_face_RknnModel_nativeClose(JNIEnv* env, jclass cls, jlong h) {
    (void)env; (void)cls;
    close_model((Model*)(intptr_t)h);
}
