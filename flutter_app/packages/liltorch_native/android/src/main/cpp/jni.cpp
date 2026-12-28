#include <jni.h>
#include <string>
#include <vector>
#include "LilTorchCore.h"
namespace {
std::string to_string(JNIEnv *env, jbyteArray a) {
    if (!a) return {};
    auto n = env->GetArrayLength(a);
    std::string s(n, '\0');
    if (n) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte*>(s.data()));
    return s;
}
}
extern "C" JNIEXPORT jint JNICALL Java_dev_liltorch_nativebridge_LilTorchNativePlugin_loadNative(JNIEnv *e,jobject,jbyteArray p) {
    auto path=to_string(e,p); return lt_load(path.c_str(),0);
}
extern "C" JNIEXPORT jint JNICALL Java_dev_liltorch_nativebridge_LilTorchNativePlugin_beginNative(JNIEnv *e,jobject,jobjectArray roles,jobjectArray texts,jint max) {
    int n=e->GetArrayLength(roles);
    if(n!=e->GetArrayLength(texts)||n<1||n>64) return -2;
    std::vector<std::string> r,t;
    for(int i=0;i<n;i++){
        auto a=(jbyteArray)e->GetObjectArrayElement(roles,i), b=(jbyteArray)e->GetObjectArrayElement(texts,i);
        r.push_back(to_string(e,a)); t.push_back(to_string(e,b));
        e->DeleteLocalRef(a); e->DeleteLocalRef(b);
    }
    std::vector<const char*> rp,tp;
    for(int i=0;i<n;i++){rp.push_back(r[i].c_str());tp.push_back(t[i].c_str());}
    return lt_begin(rp.data(),tp.data(),n,max);
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_dev_liltorch_nativebridge_LilTorchNativePlugin_nextNative(JNIEnv *e,jobject) {
    const char *p=nullptr; int n=lt_next(&p);
    if(n<0){ auto c=e->FindClass("java/lang/IllegalStateException"); e->ThrowNew(c,lt_error()); return nullptr; }
    if(n==0) return nullptr;
    auto a=e->NewByteArray(n); if(a)e->SetByteArrayRegion(a,0,n,reinterpret_cast<const jbyte*>(p)); return a;
}
extern "C" JNIEXPORT jstring JNICALL Java_dev_liltorch_nativebridge_LilTorchNativePlugin_errorNative(JNIEnv *e,jobject) {return e->NewStringUTF(lt_error());}
extern "C" JNIEXPORT void JNICALL Java_dev_liltorch_nativebridge_LilTorchNativePlugin_resetNative(JNIEnv*,jobject) {lt_reset();}
extern "C" JNIEXPORT void JNICALL Java_dev_liltorch_nativebridge_LilTorchNativePlugin_unloadNative(JNIEnv*,jobject) {lt_unload();}
