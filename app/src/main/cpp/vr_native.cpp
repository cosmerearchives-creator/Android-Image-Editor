#include <jni.h>
#include <atomic>
#include <chrono>
#include <thread>
#include <mutex>
#include <vector>
#include <cmath>
#include "vr_ui.h"
#include <cstring>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>

namespace {
std::atomic<bool> stopRequested{false};
bool pointerOnPanel(const XrPosef& pose,const XrVector3f& center,
                    float scale,float angle,float& sx,float& sy,
                    float width=1.45f,float height=1.08f) {
    const auto& q=pose.orientation;
    const float dx=-2.f*(q.x*q.z+q.w*q.y);
    const float dy=-2.f*(q.y*q.z-q.w*q.x);
    const float dz=-1.f+2.f*(q.x*q.x+q.y*q.y);
    if(dz>=-0.001f)return false;
    const float t=(center.z-pose.position.z)/dz;
    if(t<=0.f)return false;
    const float px=pose.position.x+dx*t-center.x;
    const float py=pose.position.y+dy*t-center.y;
    const float co=std::cos(angle),si=std::sin(angle);
    const float lx=(co*px+si*py)/scale;
    const float ly=(-si*px+co*py)/scale;
    sx=(lx/width+0.5f)*1024.f;
    sy=(ly/height+0.5f)*768.f;
    return sx>=0.f && sx<=1024.f && sy>=0.f && sy<=768.f;
}


std::atomic<int> batchState{0},batchPercent{0},batchCount{0};
std::atomic<int> batchReadyMode{0};
void batchMethod(JNIEnv* env,jobject activity,const char* name,
                 const char* signature,int number=0,bool flag=false){
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,name,signature);
    if(method){
        if(std::strcmp(signature,"(IZ)V")==0)
            env->CallVoidMethod(activity,method,static_cast<jint>(number),
                                static_cast<jboolean>(flag));
        else if(std::strcmp(signature,"(Z)V")==0)
            env->CallVoidMethod(activity,method,static_cast<jboolean>(flag));
        else if(std::strcmp(signature,"(I)V")==0)
            env->CallVoidMethod(activity,method,static_cast<jint>(number));
        else env->CallVoidMethod(activity,method);
    }
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();}
    env->DeleteLocalRef(cls);
}
float galleryRadiusFromJava(JNIEnv* env,jobject activity,const char* name){
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,name,"()I");
    int cm=300;
    if(method)cm=env->CallIntMethod(activity,method);
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();cm=300;}
    env->DeleteLocalRef(cls);
    return std::clamp(cm,250,500)/100.f;
}
int gallerySettingFromJava(JNIEnv* env,jobject activity,const char* name){
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,name,"()I");
    int result=0;
    if(method)result=env->CallIntMethod(activity,method);
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();result=0;}
    env->DeleteLocalRef(cls);
    return result;
}
int galleryThemeFromJava(JNIEnv* env,jobject activity,const char* name){
    return std::clamp(gallerySettingFromJava(env,activity,name),0,5);
}
void refreshBatchStats(JNIEnv* env,jobject activity,vrui::Renderer& menu){
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,"batchStats","()[I");
    if(method){
        jintArray data=static_cast<jintArray>(env->CallObjectMethod(activity,method));
        if(data&&env->GetArrayLength(data)>=2){
            jint values[2]{};
            env->GetIntArrayRegion(data,0,2,values);
            menu.batchCount=values[0];
            batchCount.store(values[0]);
            env->DeleteLocalRef(data);
        }else if(data)env->DeleteLocalRef(data);
    }
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();}
    env->DeleteLocalRef(cls);
}
bool batchPixels(JNIEnv* env,jobject activity,bool spherical,bool depth,
                 std::vector<uint8_t>& rgba,int& width,int& height){
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,"batchPixels","(ZZ)[I");
    if(!method){env->DeleteLocalRef(cls);return false;}
    jintArray pixels=static_cast<jintArray>(env->CallObjectMethod(activity,method,
                     static_cast<jboolean>(spherical),static_cast<jboolean>(depth)));
    if(env->ExceptionCheck()){
        env->ExceptionDescribe();env->ExceptionClear();
        env->DeleteLocalRef(cls);return false;
    }
    env->DeleteLocalRef(cls);
    if(!pixels)return false;
    const jsize size=env->GetArrayLength(pixels);
    jint dims[2]{};
    if(size>=3)env->GetIntArrayRegion(pixels,0,2,dims);
    width=dims[0];height=dims[1];
    if(width<=0||height<=0||(width>4096 && !(width==5760 && height==1440))||height>4096||
       int64_t(width)*height+2!=size){
        env->DeleteLocalRef(pixels);return false;
    }
    std::vector<jint> argb(size_t(width)*height);
    env->GetIntArrayRegion(pixels,2,width*height,argb.data());
    env->DeleteLocalRef(pixels);
    rgba.resize(argb.size()*4u);
    for(size_t i=0;i<argb.size();++i){
        const uint32_t p=static_cast<uint32_t>(argb[i]);
        rgba[i*4]=uint8_t(p>>16);rgba[i*4+1]=uint8_t(p>>8);
        rgba[i*4+2]=uint8_t(p);rgba[i*4+3]=uint8_t(p>>24);
    }
    return true;
}
bool tryLoadEnvironmentAsset(JNIEnv* env,jobject activity,vrui::Renderer& renderer){
    const int theme=renderer.galleryTheme;
    renderer.resetEnvironmentScene(theme);
    if(renderer.environmentAttempted)return renderer.environmentVertices>0;
    renderer.environmentAttempted=true;
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,"loadEnvironmentMesh","(I)[F");
    if(!method){
        if(env->ExceptionCheck())env->ExceptionClear();
        env->DeleteLocalRef(cls);return false;
    }
    jfloatArray data=static_cast<jfloatArray>(
        env->CallObjectMethod(activity,method,static_cast<jint>(theme)));
    env->DeleteLocalRef(cls);
    if(env->ExceptionCheck()){
        env->ExceptionDescribe();env->ExceptionClear();return false;
    }
    if(!data)return false;
    jsize count=env->GetArrayLength(data);
    if(count<=0||count%20!=0||count>3600000){
        env->DeleteLocalRef(data);return false;
    }
    std::vector<float> vertices(static_cast<size_t>(count));
    env->GetFloatArrayRegion(data,0,count,vertices.data());
    env->DeleteLocalRef(data);
    if(env->ExceptionCheck()){
        env->ExceptionDescribe();env->ExceptionClear();return false;
    }
    bool success=renderer.uploadEnvironmentMesh(vertices);
    if(success){
        jclass textureCls=env->GetObjectClass(activity);
        jmethodID textureMethod=env->GetMethodID(textureCls,
            "loadEnvironmentTexture","(I)[I");
        if(textureMethod){
            jintArray texture=static_cast<jintArray>(
                env->CallObjectMethod(activity,textureMethod,static_cast<jint>(theme)));
            if(env->ExceptionCheck()){
                env->ExceptionDescribe();env->ExceptionClear();
            }else if(texture){
                const jsize length=env->GetArrayLength(texture);
                jint dimensions[2]{};
                if(length>=2)env->GetIntArrayRegion(texture,0,2,dimensions);
                const int width=dimensions[0],height=dimensions[1];
                if(width>0&&height>0&&width<=512&&height<=512&&
                   static_cast<int64_t>(width)*height+2==length){
                    std::vector<jint> pixels(static_cast<size_t>(width)*height);
                    env->GetIntArrayRegion(texture,2,width*height,pixels.data());
                    std::vector<uint8_t> rgba(pixels.size()*4u);
                    for(size_t i=0;i<pixels.size();++i){
                        uint32_t p=static_cast<uint32_t>(pixels[i]);
                        rgba[i*4]=static_cast<uint8_t>(p>>16);
                        rgba[i*4+1]=static_cast<uint8_t>(p>>8);
                        rgba[i*4+2]=static_cast<uint8_t>(p);
                        rgba[i*4+3]=static_cast<uint8_t>(p>>24);
                    }
                    renderer.uploadEnvironmentTexture(rgba,width,height);
                }
                env->DeleteLocalRef(texture);
            }
        }else if(env->ExceptionCheck())env->ExceptionClear();
        env->DeleteLocalRef(textureCls);
        // Optional maps are strictly bounded and loaded only once per theme.
        // Missing maps are valid: their shader samplers use neutral defaults.
        jclass materialCls=env->GetObjectClass(activity);
        jmethodID materialMethod=env->GetMethodID(materialCls,
            "loadEnvironmentMaterialMap","(II)[I");
        if(materialMethod){
            for(int slot=1;slot<=3;++slot){
                jintArray array=static_cast<jintArray>(env->CallObjectMethod(
                    activity,materialMethod,static_cast<jint>(theme),
                    static_cast<jint>(slot)));
                if(env->ExceptionCheck()){
                    env->ExceptionDescribe();env->ExceptionClear();
                    continue;
                }
                if(!array)continue;
                jsize count=env->GetArrayLength(array);
                jint dims[2]{};
                if(count>=2)env->GetIntArrayRegion(array,0,2,dims);
                const int w=dims[0],h=dims[1];
                if(w>0&&h>0&&w<=512&&h<=512&&
                   static_cast<int64_t>(w)*h+2==count){
                    std::vector<jint> pixels(static_cast<size_t>(w)*h);
                    env->GetIntArrayRegion(array,2,w*h,pixels.data());
                    std::vector<uint8_t> rgba(pixels.size()*4u);
                    for(size_t i=0;i<pixels.size();++i){
                        uint32_t p=static_cast<uint32_t>(pixels[i]);
                        rgba[i*4]=uint8_t(p>>16);
                        rgba[i*4+1]=uint8_t(p>>8);
                        rgba[i*4+2]=uint8_t(p);
                        rgba[i*4+3]=uint8_t(p>>24);
                    }
                    renderer.uploadEnvironmentMaterialMap(rgba,w,h,slot);
                }
                env->DeleteLocalRef(array);
            }
        }else if(env->ExceptionCheck())env->ExceptionClear();
        env->DeleteLocalRef(materialCls);
    }
    __android_log_print(ANDROID_LOG_INFO,"ImageEditorXR","%s",
        success?"Environment glTF mesh uploaded":"Environment glTF mesh disabled; shader fallback active");
    return success;
}
// Load one externally authored chair. Missing model/maps leave the museum
// functional; no model rendering work happens on the non-GL worker.
bool tryLoadChairAsset(JNIEnv* env,jobject activity,vrui::Renderer& renderer){
    if(renderer.chairAttempted)return renderer.chairVertices>0;
    renderer.chairAttempted=true;
    jclass cls=env->GetObjectClass(activity);
    jmethodID meshMethod=env->GetMethodID(cls,"loadImportedChairMesh","()[F");
    if(!meshMethod){
        if(env->ExceptionCheck())env->ExceptionClear();
        env->DeleteLocalRef(cls);
        return false;
    }
    jfloatArray mesh=static_cast<jfloatArray>(env->CallObjectMethod(
        activity,meshMethod));
    if(env->ExceptionCheck()){
        env->ExceptionDescribe();env->ExceptionClear();mesh=nullptr;
    }
    bool okay=false;
    if(mesh){
        int count=env->GetArrayLength(mesh);
        if(count>0&&count%20==0&&count<=3600000){
            std::vector<float> vertices(static_cast<size_t>(count));
            env->GetFloatArrayRegion(mesh,0,count,vertices.data());
            if(env->ExceptionCheck()){
                env->ExceptionDescribe();env->ExceptionClear();
            }else okay=renderer.uploadChairMesh(vertices);
        }
        env->DeleteLocalRef(mesh);
    }
    if(!okay){env->DeleteLocalRef(cls);return false;}
    jmethodID mapMethod=env->GetMethodID(cls,"loadImportedChairMap","(I)[I");
    if(mapMethod){
        for(int slot=0;slot<=2;++slot){
            jintArray array=static_cast<jintArray>(env->CallObjectMethod(
                activity,mapMethod,static_cast<jint>(slot)));
            if(env->ExceptionCheck()){
                env->ExceptionDescribe();env->ExceptionClear();continue;
            }
            if(!array)continue;
            jsize count=env->GetArrayLength(array);
            jint dimensions[2]{};
            if(count>=2)env->GetIntArrayRegion(array,0,2,dimensions);
            const int w=dimensions[0],h=dimensions[1];
            if(w>0&&h>0&&w<=512&&h<=512&&
               int64_t(w)*h+2==count){
                std::vector<jint> pixels(static_cast<size_t>(w)*h);
                env->GetIntArrayRegion(array,2,w*h,pixels.data());
                std::vector<uint8_t> rgba(pixels.size()*4u);
                for(size_t i=0;i<pixels.size();++i){
                    uint32_t color=static_cast<uint32_t>(pixels[i]);
                    rgba[i*4]=uint8_t(color>>16);
                    rgba[i*4+1]=uint8_t(color>>8);
                    rgba[i*4+2]=uint8_t(color);
                    rgba[i*4+3]=uint8_t(color>>24);
                }
                renderer.uploadChairMap(rgba,w,h,slot);
            }
            env->DeleteLocalRef(array);
        }
    }else if(env->ExceptionCheck())env->ExceptionClear();
    env->DeleteLocalRef(cls);
    __android_log_print(ANDROID_LOG_INFO,"ImageEditorXR",
        "Imported CC BY chair: %s",renderer.chairMaps[0]?
        "model and texture ready":"texture missing; chair hidden");
    return renderer.chairVertices>0&&renderer.chairMaps[0]!=0;
}
void stopGalleryVideos(JNIEnv* env,jobject activity,vrui::Renderer& renderer){
    batchMethod(env,activity,"stopGalleryVideos","()V");
    renderer.clearVideoTextures();
}
void startGalleryVideos(JNIEnv* env,jobject activity,vrui::Renderer& renderer){
    jclass cls=env->GetObjectClass(activity);
    jmethodID tiles=env->GetMethodID(cls,"galleryVideoTileSlots","()[I");
    if(tiles){
        jintArray array=static_cast<jintArray>(env->CallObjectMethod(activity,tiles));
        if(array){
            jsize count=env->GetArrayLength(array);
            std::vector<jint> slots(size_t(count),0);
            if(count>0)env->GetIntArrayRegion(array,0,count,slots.data());
            renderer.setVideoTileSlots(std::vector<int>(slots.begin(),slots.end()));
            env->DeleteLocalRef(array);
        }
    }
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();}
    renderer.createVideoTextures();
    jmethodID begin=env->GetMethodID(cls,"startGalleryVideos","([I)V");
    if(begin){
        jintArray textures=env->NewIntArray(6);
        jint ids[6];
        for(int i=0;i<6;i++)ids[i]=static_cast<jint>(renderer.videoTextures[i]);
        env->SetIntArrayRegion(textures,0,6,ids);
        env->CallVoidMethod(activity,begin,textures);
        env->DeleteLocalRef(textures);
    }
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();}
    env->DeleteLocalRef(cls);
}
void updateGalleryVideos(JNIEnv* env,jobject activity){
    batchMethod(env,activity,"updateGalleryVideoFrames","()V");
}
bool loadBatchView(JNIEnv* env,jobject activity,vrui::Renderer& renderer,
                   int mode){
    const bool spherical=mode==2||mode==3;
    std::vector<uint8_t> color,depth;
    int width=0,height=0,dw=0,dh=0;
    if(!batchPixels(env,activity,spherical,false,color,width,height))return false;
    if(!batchPixels(env,activity,spherical,true,depth,dw,dh))return false;
    if(spherical){
        renderer.uploadSphere(color,width,height);
        renderer.uploadSphereDepth(depth,dw,dh);
    }
    return true;
}
std::atomic<int> vrUpdateState{0};
std::atomic<int> vrUpdatePercent{0};
void requestUpdateFromVr(JNIEnv* env,jobject activity) {
    jclass cls=env->GetObjectClass(activity);
    jmethodID method=env->GetMethodID(cls,"requestVrUpdateCheck","()V");
    if(method)env->CallVoidMethod(activity,method);
    if(env->ExceptionCheck()){env->ExceptionDescribe();env->ExceptionClear();}
    env->DeleteLocalRef(cls);
}
constexpr const char* LOG_TAG = "ImageEditorXR";
void log(const char* message) { __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "%s", message); }
void check(XrResult result, const char* step) {
    if (XR_FAILED(result)) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s failed: %d", step, result);
        throw step;
    }
}
struct XrResources {
    XrInstance instance{XR_NULL_HANDLE};
    XrSession session{XR_NULL_HANDLE};
    XrSpace space{XR_NULL_HANDLE};
    XrSwapchain swapchain{XR_NULL_HANDLE};
    XrActionSet actionSet{XR_NULL_HANDLE};
    XrAction triggerAction{XR_NULL_HANDLE};
    XrAction aimAction{XR_NULL_HANDLE};
    XrAction stickAction{XR_NULL_HANDLE};
    XrAction galleryMoveAction{XR_NULL_HANDLE};
    XrAction gripAction{XR_NULL_HANDLE};
    XrAction leftGripAction{XR_NULL_HANDLE};
    XrAction leftAimAction{XR_NULL_HANDLE};
    XrAction leftGripPoseAction{XR_NULL_HANDLE};
    XrAction exitViewAction{XR_NULL_HANDLE};
    XrSpace leftAimSpace{XR_NULL_HANDLE};
    XrSpace leftGripPoseSpace{XR_NULL_HANDLE};
    XrSpace aimSpace{XR_NULL_HANDLE};
    EGLDisplay display{EGL_NO_DISPLAY};
    EGLContext context{EGL_NO_CONTEXT};
    EGLSurface surface{EGL_NO_SURFACE};
    GLuint fbo{0},depthBuffer{0};
    ~XrResources() {
        if (depthBuffer) glDeleteRenderbuffers(1, &depthBuffer);
        if (fbo) glDeleteFramebuffers(1, &fbo);
        if (aimSpace != XR_NULL_HANDLE) xrDestroySpace(aimSpace);
        if (leftAimSpace != XR_NULL_HANDLE) xrDestroySpace(leftAimSpace);
        if (leftGripPoseSpace != XR_NULL_HANDLE) xrDestroySpace(leftGripPoseSpace);
        if (swapchain != XR_NULL_HANDLE) xrDestroySwapchain(swapchain);
        if (space != XR_NULL_HANDLE) xrDestroySpace(space);
        if (actionSet != XR_NULL_HANDLE) xrDestroyActionSet(actionSet);
        if (session != XR_NULL_HANDLE) xrDestroySession(session);
        if (instance != XR_NULL_HANDLE) xrDestroyInstance(instance);
        if (display != EGL_NO_DISPLAY) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
            eglTerminate(display);
        }
    }
};
XrPath path(XrInstance instance, const char* name) {
    XrPath result{};
    check(xrStringToPath(instance, name, &result), "xrStringToPath");
    return result;
}
void run(JNIEnv* env, jobject activity) {
    XrResources r;
    JavaVM* vm = nullptr;
    env->GetJavaVM(&vm);
    PFN_xrInitializeLoaderKHR initializeLoader = nullptr;
    check(xrGetInstanceProcAddr(XR_NULL_HANDLE, "xrInitializeLoaderKHR",
                                reinterpret_cast<PFN_xrVoidFunction*>(&initializeLoader)), "loader entry");
    XrLoaderInitInfoAndroidKHR loaderInfo{XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR};
    loaderInfo.applicationVM = vm;
    loaderInfo.applicationContext = activity;
    check(initializeLoader(reinterpret_cast<XrLoaderInitInfoBaseHeaderKHR*>(&loaderInfo)), "initialize loader");

    const char* extensions[] = {
        XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,
        XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME
    };
    XrInstanceCreateInfoAndroidKHR androidInfo{XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR};
    androidInfo.applicationVM = vm;
    androidInfo.applicationActivity = activity;
    XrInstanceCreateInfo info{XR_TYPE_INSTANCE_CREATE_INFO};
    info.next = &androidInfo;
    std::strncpy(info.applicationInfo.applicationName, "Android Image Editor", XR_MAX_APPLICATION_NAME_SIZE - 1);
    std::strncpy(info.applicationInfo.engineName, "Native Quest 2", XR_MAX_ENGINE_NAME_SIZE - 1);
    info.applicationInfo.apiVersion = XR_CURRENT_API_VERSION;
    info.enabledExtensionCount = 2;
    info.enabledExtensionNames = extensions;
    check(xrCreateInstance(&info, &r.instance), "xrCreateInstance");

    XrSystemGetInfo systemInfo{XR_TYPE_SYSTEM_GET_INFO};
    systemInfo.formFactor = XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY;
    XrSystemId system = XR_NULL_SYSTEM_ID;
    check(xrGetSystem(r.instance, &systemInfo, &system), "xrGetSystem");

    r.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (r.display == EGL_NO_DISPLAY || !eglInitialize(r.display, nullptr, nullptr))
        throw "EGL initialize";
    const EGLint attribs[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                             EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
                             EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8,
                             EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLConfig config{};
    EGLint configCount = 0;
    if (!eglChooseConfig(r.display, attribs, &config, 1, &configCount) || !configCount)
        throw "EGL choose config";
    const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    r.context = eglCreateContext(r.display, config, EGL_NO_CONTEXT, contextAttribs);
    const EGLint surfaceAttribs[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    r.surface = eglCreatePbufferSurface(r.display, config, surfaceAttribs);
    if (r.context == EGL_NO_CONTEXT || r.surface == EGL_NO_SURFACE ||
        !eglMakeCurrent(r.display, r.surface, r.surface, r.context))
        throw "EGL context";
    EGLint configId = 0;
    eglGetConfigAttrib(r.display, config, EGL_CONFIG_ID, &configId);
    PFN_xrGetOpenGLESGraphicsRequirementsKHR getGlesRequirements = nullptr;
    check(xrGetInstanceProcAddr(r.instance, "xrGetOpenGLESGraphicsRequirementsKHR",
          reinterpret_cast<PFN_xrVoidFunction*>(&getGlesRequirements)), "GLES requirements entry");
    XrGraphicsRequirementsOpenGLESKHR requirements{XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR};
    check(getGlesRequirements(r.instance, system, &requirements), "GLES requirements");
    XrGraphicsBindingOpenGLESAndroidKHR binding{XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR};
    binding.display = r.display;
    binding.config = config;
    binding.context = r.context;
    XrSessionCreateInfo sessionInfo{XR_TYPE_SESSION_CREATE_INFO};
    sessionInfo.next = &binding;
    sessionInfo.systemId = system;
    check(xrCreateSession(r.instance, &sessionInfo, &r.session), "xrCreateSession");

    XrReferenceSpaceCreateInfo spaceInfo{XR_TYPE_REFERENCE_SPACE_CREATE_INFO};
    spaceInfo.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_LOCAL;
    spaceInfo.poseInReferenceSpace.orientation.w = 1.f;
    check(xrCreateReferenceSpace(r.session, &spaceInfo, &r.space), "xrCreateReferenceSpace");

    XrActionSetCreateInfo actionSetInfo{XR_TYPE_ACTION_SET_CREATE_INFO};
    std::strcpy(actionSetInfo.actionSetName, "gallery");
    std::strcpy(actionSetInfo.localizedActionSetName, "Gallery");
    check(xrCreateActionSet(r.instance, &actionSetInfo, &r.actionSet), "xrCreateActionSet");
    XrPath rightHand = path(r.instance, "/user/hand/right");
    XrPath leftHand = path(r.instance, "/user/hand/left");
    XrActionCreateInfo actionInfo{XR_TYPE_ACTION_CREATE_INFO};
    actionInfo.actionType = XR_ACTION_TYPE_FLOAT_INPUT;
    std::strcpy(actionInfo.actionName, "select");
    std::strcpy(actionInfo.localizedActionName, "Select");
    actionInfo.countSubactionPaths = 1;
    actionInfo.subactionPaths = &rightHand;
    check(xrCreateAction(r.actionSet, &actionInfo, &r.triggerAction), "xrCreateAction");
    XrActionCreateInfo aimInfo{XR_TYPE_ACTION_CREATE_INFO};
    aimInfo.actionType = XR_ACTION_TYPE_POSE_INPUT;
    std::strcpy(aimInfo.actionName, "aim");
    std::strcpy(aimInfo.localizedActionName, "Controller Aim");
    aimInfo.countSubactionPaths = 1;
    aimInfo.subactionPaths = &rightHand;
    check(xrCreateAction(r.actionSet, &aimInfo, &r.aimAction), "xrCreateAimAction");
    XrActionCreateInfo stickInfo{XR_TYPE_ACTION_CREATE_INFO};
    stickInfo.actionType=XR_ACTION_TYPE_VECTOR2F_INPUT;
    std::strcpy(stickInfo.actionName,"zoom_stick");
    std::strcpy(stickInfo.localizedActionName,"Zoom Stick");
    stickInfo.countSubactionPaths=1;
    stickInfo.subactionPaths=&rightHand;
    check(xrCreateAction(r.actionSet,&stickInfo,&r.stickAction),"xrCreateStickAction");
    XrActionCreateInfo sizeInfo{XR_TYPE_ACTION_CREATE_INFO};
    sizeInfo.actionType=XR_ACTION_TYPE_VECTOR2F_INPUT;
    std::strcpy(sizeInfo.actionName,"gallery_move_stick");
    std::strcpy(sizeInfo.localizedActionName,"Turn and Elevate");
    sizeInfo.countSubactionPaths=1;
    sizeInfo.subactionPaths=&leftHand;
    check(xrCreateAction(r.actionSet,&sizeInfo,&r.galleryMoveAction),"xrCreateGalleryMoveAction");
    XrActionCreateInfo gripInfo{XR_TYPE_ACTION_CREATE_INFO};
    gripInfo.actionType=XR_ACTION_TYPE_FLOAT_INPUT;
    std::strcpy(gripInfo.actionName,"move_grip");
    std::strcpy(gripInfo.localizedActionName,"Move Menu");
    gripInfo.countSubactionPaths=1;
    gripInfo.subactionPaths=&rightHand;
    check(xrCreateAction(r.actionSet,&gripInfo,&r.gripAction),"xrCreateGripAction");
    XrActionCreateInfo leftAimInfo{XR_TYPE_ACTION_CREATE_INFO};
    leftAimInfo.actionType=XR_ACTION_TYPE_POSE_INPUT;
    std::strcpy(leftAimInfo.actionName,"left_aim");
    std::strcpy(leftAimInfo.localizedActionName,"Left Controller Aim");
    leftAimInfo.countSubactionPaths=1;
    leftAimInfo.subactionPaths=&leftHand;
    check(xrCreateAction(r.actionSet,&leftAimInfo,&r.leftAimAction),"xrCreateLeftAimAction");
    XrActionCreateInfo leftPoseInfo{XR_TYPE_ACTION_CREATE_INFO};
    leftPoseInfo.actionType=XR_ACTION_TYPE_POSE_INPUT;
    std::strcpy(leftPoseInfo.actionName,"left_grip_pose");
    std::strcpy(leftPoseInfo.localizedActionName,"Left Controller Fallback Pose");
    leftPoseInfo.countSubactionPaths=1;
    leftPoseInfo.subactionPaths=&leftHand;
    check(xrCreateAction(r.actionSet,&leftPoseInfo,&r.leftGripPoseAction),"xrCreateLeftGripPoseAction");
    XrActionCreateInfo leftGripInfo{XR_TYPE_ACTION_CREATE_INFO};
    leftGripInfo.actionType=XR_ACTION_TYPE_FLOAT_INPUT;
    std::strcpy(leftGripInfo.actionName,"left_move_grip");
    std::strcpy(leftGripInfo.localizedActionName,"Left Move Menu");
    leftGripInfo.countSubactionPaths=1;
    leftGripInfo.subactionPaths=&leftHand;
    check(xrCreateAction(r.actionSet,&leftGripInfo,&r.leftGripAction),"xrCreateLeftGripAction");
    XrActionCreateInfo exitInfo{XR_TYPE_ACTION_CREATE_INFO};
    exitInfo.actionType=XR_ACTION_TYPE_BOOLEAN_INPUT;
    std::strcpy(exitInfo.actionName,"exit_immersive");
    std::strcpy(exitInfo.localizedActionName,"Return to Gallery");
    exitInfo.countSubactionPaths=1;
    exitInfo.subactionPaths=&rightHand;
    check(xrCreateAction(r.actionSet,&exitInfo,&r.exitViewAction),"xrCreateExitViewAction");
    const XrActionSuggestedBinding suggested[] = {
        {r.triggerAction, path(r.instance, "/user/hand/right/input/trigger/value")},
        {r.aimAction, path(r.instance, "/user/hand/right/input/aim/pose")},
        {r.stickAction, path(r.instance, "/user/hand/right/input/thumbstick")},
        {r.gripAction, path(r.instance, "/user/hand/right/input/squeeze/value")},
        {r.leftAimAction, path(r.instance, "/user/hand/left/input/aim/pose")},
        {r.leftGripPoseAction, path(r.instance, "/user/hand/left/input/grip/pose")},
        {r.leftGripAction, path(r.instance, "/user/hand/left/input/squeeze/value")},
        {r.exitViewAction, path(r.instance, "/user/hand/right/input/thumbstick/click")},
        {r.galleryMoveAction, path(r.instance, "/user/hand/left/input/thumbstick")},
    };
    XrInteractionProfileSuggestedBinding profile{XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING};
    profile.interactionProfile = path(r.instance, "/interaction_profiles/oculus/touch_controller");
    profile.countSuggestedBindings = sizeof(suggested)/sizeof(suggested[0]);
    profile.suggestedBindings = suggested;
    check(xrSuggestInteractionProfileBindings(r.instance, &profile), "xrSuggestInteractionProfileBindings");
    XrSessionActionSetsAttachInfo attach{XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO};
    attach.countActionSets = 1;
    attach.actionSets = &r.actionSet;
    check(xrAttachSessionActionSets(r.session, &attach), "xrAttachSessionActionSets");
    XrActionSpaceCreateInfo aimSpaceInfo{XR_TYPE_ACTION_SPACE_CREATE_INFO};
    aimSpaceInfo.action = r.aimAction;
    aimSpaceInfo.subactionPath = rightHand;
    aimSpaceInfo.poseInActionSpace.orientation.w = 1.f;
    check(xrCreateActionSpace(r.session, &aimSpaceInfo, &r.aimSpace), "xrCreateActionSpace");
    XrActionSpaceCreateInfo leftSpaceInfo{XR_TYPE_ACTION_SPACE_CREATE_INFO};
    leftSpaceInfo.action=r.leftAimAction;
    leftSpaceInfo.subactionPath=leftHand;
    leftSpaceInfo.poseInActionSpace.orientation.w=1.f;
    check(xrCreateActionSpace(r.session,&leftSpaceInfo,&r.leftAimSpace),"xrCreateLeftActionSpace");
    XrActionSpaceCreateInfo leftFallbackInfo{XR_TYPE_ACTION_SPACE_CREATE_INFO};
    leftFallbackInfo.action=r.leftGripPoseAction;
    leftFallbackInfo.subactionPath=leftHand;
    leftFallbackInfo.poseInActionSpace.orientation.w=1.f;
    check(xrCreateActionSpace(r.session,&leftFallbackInfo,&r.leftGripPoseSpace),
          "xrCreateLeftGripPoseSpace");

    uint32_t formatsCount = 0;
    check(xrEnumerateSwapchainFormats(r.session, 0, &formatsCount, nullptr), "swapchain formats count");
    std::vector<int64_t> formats(formatsCount);
    check(xrEnumerateSwapchainFormats(r.session, formatsCount, &formatsCount, formats.data()), "swapchain formats");
    int64_t preferred = GL_RGBA8;
    bool available = false;
    for (auto f : formats) if (f == preferred) available = true;
    if (!available) throw "RGBA8 swapchain unavailable";

    // A compositor quad is fixed in local world space, so it stays put when the user turns.
    XrSwapchainCreateInfo swapInfo{XR_TYPE_SWAPCHAIN_CREATE_INFO};
    swapInfo.usageFlags = XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT;
    swapInfo.format = preferred;
    swapInfo.sampleCount = 1;
    // One double-width swapchain: each eye reads its own 1024x768 rectangle.
    swapInfo.width = 2048;
    swapInfo.height = 768;
    swapInfo.faceCount = 1;
    swapInfo.arraySize = 1;
    swapInfo.mipCount = 1;
    check(xrCreateSwapchain(r.session, &swapInfo, &r.swapchain), "xrCreateSwapchain");
    uint32_t imagesCount = 0;
    check(xrEnumerateSwapchainImages(r.swapchain, 0, &imagesCount, nullptr), "swapchain images count");
    std::vector<XrSwapchainImageOpenGLESKHR> images(imagesCount);
    for (auto& image : images) image.type = XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR;
    check(xrEnumerateSwapchainImages(r.swapchain, imagesCount, &imagesCount,
          reinterpret_cast<XrSwapchainImageBaseHeader*>(images.data())), "swapchain images");
    glGenFramebuffers(1, &r.fbo);
    vrui::Renderer menu;
    menu.poolActive=gallerySettingFromJava(env,activity,"poolActive")!=0;
    if (!menu.initialize()) throw "VR menu shader initialization";
    menu.galleryTheme=galleryThemeFromJava(env,activity,"loadGalleryTheme");
    menu.galleryRadius=galleryRadiusFromJava(env,activity,"galleryRadiusCm");
    menu.galleryDetail=galleryThemeFromJava(env,activity,"gallerySceneryDetail")!=0;
    vrui::Page page=vrui::Page::Gallery;
    bool leftPointer=false;float leftPointerX=0,leftPointerY=0;
    bool wasPressed = false;
    bool wasB=false;
    // One grip translates the canvas. Two grips translate, scale, and rotate around Z.
    enum class DragMode {None, Right, Left, Both};
    DragMode dragMode=DragMode::None;
    XrVector3f dragOrigin{0.f,0.f,0.f};
    XrVector3f dragPanel{0.f,0.f,-1.9f};
    XrVector3f panelPosition{0.f,0.f,-1.9f};
    float panelScale=1.f, panelAngle=0.f;
    float startScale=1.f,startAngle=0.f,startDistance=1.f,startHandAngle=0.f;
    XrVector3f startMidpoint{0.f,0.f,0.f};
    XrVector3f anchorWorld{0.f,0.f,-1.9f};
    XrVector3f anchorLocal{0.f,0.f,0.f};
    int batchStatsTick=44;
    float galleryX=0.f,galleryZ=0.f,galleryY=0.f,galleryYaw=0.f,galleryTime=0.f;
    auto lastFrame=std::chrono::steady_clock::now();
    bool running = false;
    log("OpenXR compositor initialized");
    while (!stopRequested.load()) {
        XrEventDataBuffer event{XR_TYPE_EVENT_DATA_BUFFER};
        while (xrPollEvent(r.instance, &event) == XR_SUCCESS) {
            if (event.type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED) {
                const auto& changed = *reinterpret_cast<const XrEventDataSessionStateChanged*>(&event);
                if (changed.state == XR_SESSION_STATE_READY && !running) {
                    XrSessionBeginInfo begin{XR_TYPE_SESSION_BEGIN_INFO};
                    begin.primaryViewConfigurationType = XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
                    check(xrBeginSession(r.session, &begin), "xrBeginSession");
                    running = true;
                } else if (changed.state == XR_SESSION_STATE_STOPPING && running) {
                    xrEndSession(r.session);
                    running = false;
                } else if (changed.state == XR_SESSION_STATE_EXITING ||
                           changed.state == XR_SESSION_STATE_LOSS_PENDING) {
                    stopRequested.store(true);
                }
            }
            event = {XR_TYPE_EVENT_DATA_BUFFER};
        }
        if (!running) {
            std::this_thread::sleep_for(std::chrono::milliseconds(25));
            continue;
        }
        XrFrameWaitInfo waitInfo{XR_TYPE_FRAME_WAIT_INFO};
        XrFrameState frameState{XR_TYPE_FRAME_STATE};
        check(xrWaitFrame(r.session, &waitInfo, &frameState), "xrWaitFrame");
        XrFrameBeginInfo beginFrame{XR_TYPE_FRAME_BEGIN_INFO};
        check(xrBeginFrame(r.session, &beginFrame), "xrBeginFrame");
        XrCompositionLayerQuad quads[2]{
            {XR_TYPE_COMPOSITION_LAYER_QUAD},
            {XR_TYPE_COMPOSITION_LAYER_QUAD}
        };
        const XrCompositionLayerBaseHeader* layers[] = {
            reinterpret_cast<const XrCompositionLayerBaseHeader*>(&quads[0]),
            reinterpret_cast<const XrCompositionLayerBaseHeader*>(&quads[1]),
        };
        XrCompositionLayerProjection projection{XR_TYPE_COMPOSITION_LAYER_PROJECTION};
        XrCompositionLayerProjectionView projectionViews[2]{
            {XR_TYPE_COMPOSITION_LAYER_PROJECTION_VIEW},
            {XR_TYPE_COMPOSITION_LAYER_PROJECTION_VIEW}
        };
        XrView sceneViews[2]{{XR_TYPE_VIEW},{XR_TYPE_VIEW}};
        bool sphereFrame=false;
        uint32_t layerCount = 0;
        if (frameState.shouldRender) {
            XrActiveActionSet active{r.actionSet, XR_NULL_PATH};
            XrActionsSyncInfo sync{XR_TYPE_ACTIONS_SYNC_INFO};
            sync.countActiveActionSets = 1;
            sync.activeActionSets = &active;
            xrSyncActions(r.session, &sync);
            XrActionStateGetInfo get{XR_TYPE_ACTION_STATE_GET_INFO};
            get.action = r.triggerAction;
            get.subactionPath = rightHand;
            XrActionStateFloat pressed{XR_TYPE_ACTION_STATE_FLOAT};
            xrGetActionStateFloat(r.session, &get, &pressed);
            XrActionStateGetInfo sizeGet{XR_TYPE_ACTION_STATE_GET_INFO};
            sizeGet.action=r.galleryMoveAction;
            sizeGet.subactionPath=leftHand;
            XrActionStateVector2f galleryMoveStick{XR_TYPE_ACTION_STATE_VECTOR2F};
            xrGetActionStateVector2f(r.session,&sizeGet,&galleryMoveStick);
            XrActionStateGetInfo exitGet{XR_TYPE_ACTION_STATE_GET_INFO};
            exitGet.action=r.exitViewAction;
            exitGet.subactionPath=rightHand;
            XrActionStateBoolean exitView{XR_TYPE_ACTION_STATE_BOOLEAN};
            xrGetActionStateBoolean(r.session,&exitGet,&exitView);

            XrActionStateGetInfo stickGet{XR_TYPE_ACTION_STATE_GET_INFO};
            stickGet.action=r.stickAction;
            stickGet.subactionPath=rightHand;
            XrActionStateVector2f stick{XR_TYPE_ACTION_STATE_VECTOR2F};
            xrGetActionStateVector2f(r.session,&stickGet,&stick);
            XrActionStateGetInfo gripGet{XR_TYPE_ACTION_STATE_GET_INFO};
            gripGet.action=r.gripAction;
            gripGet.subactionPath=rightHand;
            XrActionStateFloat grip{XR_TYPE_ACTION_STATE_FLOAT};
            xrGetActionStateFloat(r.session,&gripGet,&grip);
            XrActionStateGetInfo leftGripGet{XR_TYPE_ACTION_STATE_GET_INFO};
            leftGripGet.action=r.leftGripAction;
            leftGripGet.subactionPath=leftHand;
            XrActionStateFloat leftGrip{XR_TYPE_ACTION_STATE_FLOAT};
            xrGetActionStateFloat(r.session,&leftGripGet,&leftGrip);
            const auto now=std::chrono::steady_clock::now();
            const float dt=std::clamp(std::chrono::duration<float>(now-lastFrame).count(),0.f,0.1f);
            lastFrame=now;
            // Point at the world-anchored panel using the controller aim pose.
            // The OpenXR action pose is queried at the compositor's predicted display time.
            bool pointer = false;
            float pointerX = 0.f, pointerY = 0.f;
            bool validAim=false;
            XrVector3f aimPosition{0.f,0.f,0.f};
            bool validLeftAim=false;
            leftPointer=false;
            XrPosef leftPose{},rightPose{};
            XrVector3f leftPosition{0.f,0.f,0.f};
            XrActionStateGetInfo leftAimGet{XR_TYPE_ACTION_STATE_GET_INFO};
            leftAimGet.action=r.leftAimAction;
            leftAimGet.subactionPath=leftHand;
            XrActionStatePose leftAimState{XR_TYPE_ACTION_STATE_POSE};
            if(XR_SUCCEEDED(xrGetActionStatePose(r.session,&leftAimGet,&leftAimState))
                && leftAimState.isActive) {
                XrSpaceLocation leftLocation{XR_TYPE_SPACE_LOCATION};
                if(XR_SUCCEEDED(xrLocateSpace(r.leftAimSpace,r.space,frameState.predictedDisplayTime,
                                               &leftLocation)) &&
                    (leftLocation.locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT) &&
                    (leftLocation.locationFlags & XR_SPACE_LOCATION_ORIENTATION_VALID_BIT)) {
                    validLeftAim=true;
                    leftPose=leftLocation.pose;
                    leftPosition=leftLocation.pose.position;
                    leftPointer=pointerOnPanel(leftLocation.pose,panelPosition,panelScale,
                                               panelAngle,leftPointerX,leftPointerY);
                }
            }
            // Some Quest runtimes temporarily deactivate left aim while grip is
            // tracked; retain a left cursor using the grip pose as a fallback.
            if(!leftPointer){
                XrActionStateGetInfo fallbackGet{XR_TYPE_ACTION_STATE_GET_INFO};
                fallbackGet.action=r.leftGripPoseAction;
                fallbackGet.subactionPath=leftHand;
                XrActionStatePose fallbackState{XR_TYPE_ACTION_STATE_POSE};
                if(XR_SUCCEEDED(xrGetActionStatePose(r.session,&fallbackGet,&fallbackState))
                    && fallbackState.isActive){
                    XrSpaceLocation fallback{XR_TYPE_SPACE_LOCATION};
                    if(XR_SUCCEEDED(xrLocateSpace(r.leftGripPoseSpace,r.space,
                                                  frameState.predictedDisplayTime,&fallback)) &&
                       (fallback.locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT) &&
                       (fallback.locationFlags & XR_SPACE_LOCATION_ORIENTATION_VALID_BIT)){
                        float fallbackX=0.f,fallbackY=0.f;
                        const bool fallbackHit=pointerOnPanel(fallback.pose,panelPosition,
                            panelScale,panelAngle,fallbackX,fallbackY);
                        if(fallbackHit || !validLeftAim){
                            validLeftAim=true;
                            leftPose=fallback.pose;
                            leftPosition=fallback.pose.position;
                            leftPointer=fallbackHit;
                            if(fallbackHit){
                                leftPointerX=fallbackX;
                                leftPointerY=fallbackY;
                            }
                        }
                    }
                }
            }
            XrActionStateGetInfo aimGet{XR_TYPE_ACTION_STATE_GET_INFO};
            aimGet.action = r.aimAction;
            aimGet.subactionPath = rightHand;
            XrActionStatePose aimState{XR_TYPE_ACTION_STATE_POSE};
            if (XR_SUCCEEDED(xrGetActionStatePose(r.session, &aimGet, &aimState)) && aimState.isActive) {
                XrSpaceLocation location{XR_TYPE_SPACE_LOCATION};
                if (XR_SUCCEEDED(xrLocateSpace(r.aimSpace, r.space, frameState.predictedDisplayTime,
                                               &location)) &&
                    (location.locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT) &&
                    (location.locationFlags & XR_SPACE_LOCATION_ORIENTATION_VALID_BIT)) {
                    validAim=true;
                    rightPose=location.pose;
                    aimPosition=location.pose.position;
                    const auto& q = location.pose.orientation;
                    // Rotate (0,0,-1) by the controller's normalized quaternion.
                    const float dx = -2.f*(q.x*q.z + q.w*q.y);
                    const float dy = -2.f*(q.y*q.z - q.w*q.x);
                    const float dz = -1.f + 2.f*(q.x*q.x + q.y*q.y);
                    if (dz < -0.001f) {
                        const float t = (panelPosition.z - location.pose.position.z)/dz;
                        if (t > 0.f) {
                            const float x = location.pose.position.x + dx*t;
                            const float y = location.pose.position.y + dy*t;
                            const float px=x-panelPosition.x,py=y-panelPosition.y;
                            const float co=std::cos(panelAngle),si=std::sin(panelAngle);
                            const float localX=(co*px+si*py)/panelScale;
                            const float localY=(-si*px+co*py)/panelScale;
                            pointerX = (localX / 1.45f + 0.5f)*1024.f;
                            pointerY = (localY / 1.08f + 0.5f)*768.f;
                            pointer = pointerX>=0.f && pointerX<=1024.f &&
                                      pointerY>=0.f && pointerY<=768.f;
                        }
                    }
                }
            }
            const bool rightHeld=validAim&&
                grip.isActive && grip.currentState>0.6f;
            const bool leftHeld=validLeftAim&&
                leftGrip.isActive && leftGrip.currentState>0.6f;
            const DragMode nextMode=rightHeld && leftHeld ? DragMode::Both :
                rightHeld ? DragMode::Right : leftHeld ? DragMode::Left : DragMode::None;
            if(nextMode!=dragMode) {
                dragMode=nextMode;
                dragPanel=panelPosition;
                if(dragMode==DragMode::Both) {
                    startMidpoint={(aimPosition.x+leftPosition.x)*0.5f,
                                   (aimPosition.y+leftPosition.y)*0.5f,
                                   (aimPosition.z+leftPosition.z)*0.5f};
                    const float vx=aimPosition.x-leftPosition.x;
                    const float vy=aimPosition.y-leftPosition.y;
                    startDistance=std::max(0.05f,std::hypot(vx,vy));
                    startHandAngle=std::atan2(vy,vx);
                    startScale=panelScale;
                    startAngle=panelAngle;
                    // Preserve the point between the current controller targets
                    // under the hand motion rather than scaling from the panel center.
                    float anchorX=512.f,anchorY=384.f;
                    if(pointer && leftPointer){
                        anchorX=(pointerX+leftPointerX)*0.5f;
                        anchorY=(pointerY+leftPointerY)*0.5f;
                    } else if(pointer) {anchorX=pointerX;anchorY=pointerY;}
                    else if(leftPointer){anchorX=leftPointerX;anchorY=leftPointerY;}
                    anchorLocal={(anchorX/1024.f-0.5f)*1.45f,
                                 (anchorY/768.f-0.5f)*1.08f,0.f};
                    const float co=std::cos(startAngle),si=std::sin(startAngle);
                    anchorWorld={panelPosition.x+startScale*(co*anchorLocal.x-si*anchorLocal.y),
                                 panelPosition.y+startScale*(si*anchorLocal.x+co*anchorLocal.y),
                                 panelPosition.z};
                } else if(dragMode!=DragMode::None) {
                    dragOrigin=dragMode==DragMode::Right?aimPosition:leftPosition;
                }
            }
            if(dragMode==DragMode::Both) {
                const XrVector3f midpoint{(aimPosition.x+leftPosition.x)*0.5f,
                                           (aimPosition.y+leftPosition.y)*0.5f,
                                           (aimPosition.z+leftPosition.z)*0.5f};
                const float vx=aimPosition.x-leftPosition.x;
                const float vy=aimPosition.y-leftPosition.y;
                const float d=std::max(0.05f,std::hypot(vx,vy));
                panelScale=std::clamp(startScale*d/startDistance,0.5f,
                                      4.f);
                // Keep rotation planar for predictable ray intersection and no tilt discomfort.
                panelAngle=startAngle+std::remainder(std::atan2(vy,vx)-startHandAngle,
                                                      6.283185307179586f);
                const float co=std::cos(panelAngle),si=std::sin(panelAngle);
                panelPosition.x=std::clamp(anchorWorld.x+midpoint.x-startMidpoint.x-
                    panelScale*(co*anchorLocal.x-si*anchorLocal.y),-3.5f,3.5f);
                panelPosition.y=std::clamp(anchorWorld.y+midpoint.y-startMidpoint.y-
                    panelScale*(si*anchorLocal.x+co*anchorLocal.y),-2.5f,2.5f);
                panelPosition.z=std::clamp(anchorWorld.z+midpoint.z-startMidpoint.z,-4.f,-0.55f);
            } else if(dragMode!=DragMode::None) {
                const auto& hand=dragMode==DragMode::Right?aimPosition:leftPosition;
                panelPosition.x=std::clamp(dragPanel.x+hand.x-dragOrigin.x,-2.f,2.f);
                panelPosition.y=std::clamp(dragPanel.y+hand.y-dragOrigin.y,-1.5f,1.5f);
                panelPosition.z=std::clamp(dragPanel.z+hand.z-dragOrigin.z,-4.f,-0.55f);
            }
            const bool dragging=dragMode!=DragMode::None;
            if(
                     page!=vrui::Page::Sphere && stick.isActive && !dragging && std::abs(stick.currentState.y)>0.15f){
                const float oldScale=panelScale;
                panelScale=std::clamp(panelScale*std::exp(stick.currentState.y*dt),
                                      0.6f,4.f);
                if(pointer){
                    const float ax=(pointerX/1024.f-0.5f)*1.45f;
                    const float ay=(pointerY/768.f-0.5f)*1.08f;
                    const float co=std::cos(panelAngle),si=std::sin(panelAngle);
                    panelPosition.x-=(panelScale-oldScale)*(co*ax-si*ay);
                    panelPosition.y-=(panelScale-oldScale)*(si*ax+co*ay);
                }
            }
            int hovered=pointer&&!dragging?vrui::buttonAt(page,pointerX,pointerY):-1;
            if(menu.poolActive && hovered==156)hovered=-1;
            const bool triggerDown=pressed.isActive && pressed.currentState>=0.5f;
            const bool bDown=exitView.isActive && exitView.currentState;
            if(page==vrui::Page::Sphere){
                if(bDown&&!wasB){
                    stopGalleryVideos(env,activity,menu);
                    page=vrui::Page::Gallery;
                    dragMode=DragMode::None;
                    panelPosition={0.f,0.f,-1.9f};
                    panelScale=1.f;
                    panelAngle=0.f;
                }
            }else if(triggerDown&&!wasPressed&&!dragging){
                if(hovered!=156)menu.galleryResetConfirm=false;
                if(page==vrui::Page::GallerySettings && hovered>=160 && hovered<=171){
                    batchMethod(env,activity,"adjustGallerySetting","(I)V",hovered-160);
                    menu.gallerySpacing=gallerySettingFromJava(env,activity,"gallerySpacing");
                    menu.galleryDensity=gallerySettingFromJava(env,activity,"galleryDensity");
                    menu.galleryMultiplier=gallerySettingFromJava(env,activity,"galleryMultiplier");
                    menu.galleryFlyInterval=gallerySettingFromJava(env,activity,"galleryFlyInterval");
                    menu.galleryFlyOpacity=gallerySettingFromJava(env,activity,"galleryFlyOpacity");
                    menu.galleryRadius=galleryRadiusFromJava(env,activity,"galleryRadiusCm");
                }
                else if(page==vrui::Page::Gallery && hovered==156){
                    if(menu.galleryResetConfirm){
                        menu.galleryResetConfirm=false;
                        batchMethod(env,activity,"requestResetGallery","()V");
                        batchState.store(0);
                        menu.batchCount=0;
                    }else menu.galleryResetConfirm=true;
                }
                else if(page==vrui::Page::Gallery && hovered==150)
                    batchMethod(env,activity,"requestBatchImport","()V");
                else if(page==vrui::Page::Gallery && hovered==153){
                    // Only compile the optional shader after the user requests
                    // a cylindrical room. A failure cannot break VR launch.
                    if(menu.initializeGallery())
                        batchMethod(env,activity,"requestBatchView","(IZ)V",2,false);
                    else batchState.store(9);
                }
                else if(page==vrui::Page::Gallery && hovered==154)
                    batchMethod(env,activity,"requestBatchExport","(Z)V",0,false);
                else if(page==vrui::Page::Gallery && hovered==155)
                    batchMethod(env,activity,"requestBatchExport","(Z)V",0,true);
                // Theme cycling removed: sphere galleries display only photos and stars.
                else if(page==vrui::Page::Gallery && hovered==157)
                    batchMethod(env,activity,"requestSaveCylinder","(I)V",0);
                else if(page==vrui::Page::Gallery && hovered==158)
                    batchMethod(env,activity,"requestSavedCylinders","()V");
                else if(page==vrui::Page::Gallery && hovered==172)
                    batchMethod(env,activity,"requestZipGalleryImport","()V");
                else if(page==vrui::Page::Gallery && hovered==159){
                    menu.galleryResetConfirm=false;
                    menu.gallerySpacing=gallerySettingFromJava(env,activity,"gallerySpacing");
                    menu.galleryDensity=gallerySettingFromJava(env,activity,"galleryDensity");
                    menu.galleryMultiplier=gallerySettingFromJava(env,activity,"galleryMultiplier");
                    menu.galleryFlyInterval=gallerySettingFromJava(env,activity,"galleryFlyInterval");
                    menu.galleryFlyOpacity=gallerySettingFromJava(env,activity,"galleryFlyOpacity");
                    menu.galleryRadius=galleryRadiusFromJava(env,activity,"galleryRadiusCm");
                    page=vrui::Page::GallerySettings;
                }
                else if(hovered==3)page=vrui::Page::Gallery;
                else if(hovered==173)batchMethod(env,activity,"openLibrary","()V");
                else if(hovered==11)requestUpdateFromVr(env,activity);
            }
            wasPressed=triggerDown;
            wasB=bDown;

            uint32_t index = 0;
            XrSwapchainImageAcquireInfo acquire{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
            check(xrAcquireSwapchainImage(r.swapchain, &acquire, &index), "acquire image");
            XrSwapchainImageWaitInfo waitImage{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
            waitImage.timeout = XR_INFINITE_DURATION;
            check(xrWaitSwapchainImage(r.swapchain, &waitImage), "wait image");
            glBindFramebuffer(GL_FRAMEBUFFER, r.fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                                   images[index].image, 0);
            menu.batchState=batchState.load();
            menu.batchProgress=batchPercent.load();
            menu.batchCount=batchCount.load();
            if(page==vrui::Page::Gallery && ++batchStatsTick>=45){
                refreshBatchStats(env,activity,menu);
                batchStatsTick=0;
            }
            menu.updateState=vrUpdateState.load();
            menu.updatePercent=vrUpdatePercent.load();
            const int galleryReady=batchReadyMode.exchange(0);
            if(galleryReady==3 && !menu.galleryAvailable())
                menu.initializeGallery();
            if(galleryReady!=0 && (menu.galleryAvailable()) &&
               loadBatchView(env,activity,menu,galleryReady)){
                stopGalleryVideos(env,activity,menu);
                if(galleryReady==3){
                    menu.galleryRadius=galleryRadiusFromJava(env,activity,"activeCylinderRadiusCm");
                }else if(galleryReady==2){
                    menu.galleryRadius=galleryRadiusFromJava(env,activity,"galleryRadiusCm");
                }
                menu.galleryTheme=0;
                menu.galleryDetail=false;
                menu.galleryDensity=gallerySettingFromJava(env,activity,"galleryDensity");
                menu.galleryMultiplier=gallerySettingFromJava(env,activity,"galleryMultiplier");
                menu.galleryFlyInterval=gallerySettingFromJava(env,activity,"galleryFlyInterval");
                menu.galleryFlyOpacity=gallerySettingFromJava(env,activity,"galleryFlyOpacity");
                page=vrui::Page::Sphere;
                if(page==vrui::Page::Sphere && galleryReady==2)
                    startGalleryVideos(env,activity,menu);
                panelPosition={0.f,0.f,-1.9f};
                panelScale=1.f;
                panelAngle=0.f;
                galleryX=galleryZ=galleryY=galleryYaw=galleryTime=0.f;
                menu.flights={};
                dragMode=DragMode::None;
            }
            // Starfield sphere requires no 3D environment meshes or depth buffer.
            if(galleryReady>=2 && !menu.galleryAvailable()){
                // A faulty optional gallery shader must not strand the user in
                // a black VR layer. Return to the standard functional UI.
                page=vrui::Page::Gallery;
                batchState.store(9);
                log("Cylinder unavailable; staying in VR gallery menu");
            }
            if(page==vrui::Page::Sphere){
                XrViewLocateInfo locate{XR_TYPE_VIEW_LOCATE_INFO};
                locate.viewConfigurationType=XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO;
                locate.displayTime=frameState.predictedDisplayTime;
                locate.space=r.space;
                XrViewState state{XR_TYPE_VIEW_STATE};
                uint32_t viewCount=0;
                sphereFrame=XR_SUCCEEDED(xrLocateViews(r.session,&locate,&state,
                             2,&viewCount,sceneViews)) && viewCount==2 &&
                            (state.viewStateFlags & XR_VIEW_STATE_ORIENTATION_VALID_BIT);
            }
            if(page==vrui::Page::Sphere && sphereFrame){
                galleryTime+=dt;
                if(galleryMoveStick.isActive){
                    const float x=galleryMoveStick.currentState.x;
                    const float y=galleryMoveStick.currentState.y;
                    if(std::abs(x)>.15f)galleryYaw=std::remainder(galleryYaw+x*dt*.9f,6.28318530718f);
                    if(std::abs(y)>.15f)galleryY=std::clamp(galleryY+y*dt*1.6f,-2.2f,2.2f);
                }
                if(stick.isActive && std::abs(stick.currentState.y)>.15f){
                    const auto &q=sceneViews[0].pose.orientation;
                    const float fx=-2.f*(q.x*q.z+q.w*q.y);
                    const float fz=-1.f+2.f*(q.x*q.x+q.y*q.y);
                    const float inv=1.f/std::max(.0001f,std::hypot(fx,fz));
                    float nx=galleryX+fx*inv*stick.currentState.y*dt*1.6f;
                    float nz=galleryZ+fz*inv*stick.currentState.y*dt*1.6f;
                    const float radius=std::hypot(nx,nz);
                    const float limit=menu.galleryRadius-.55f;
                    if(radius>limit){nx*=limit/radius;nz*=limit/radius;}
                    galleryX=nx;galleryZ=nz;
                }
                const auto& left=sceneViews[0].pose.position;
                const auto& right=sceneViews[1].pose.position;
                const auto& q=sceneViews[0].pose.orientation;
                using Flights=vrui::GalleryFlights;
                Flights::Point viewer{galleryX+(left.x+right.x)*.5f,
                    std::clamp(galleryY+(left.y+right.y)*.5f,-2.35f,2.35f),galleryZ+(left.z+right.z)*.5f};
                float limit=menu.galleryRadius-.25f;
                float scale=limit/std::max(limit,std::hypot(viewer.x,viewer.z));
                viewer.x*=scale;
                viewer.z*=scale;
                Flights::Point forward{-2.f*(q.x*q.z+q.w*q.y),2.f*(q.w*q.x-q.y*q.z),
                    -1.f+2.f*(q.x*q.x+q.y*q.y)};
                menu.flights.update(galleryTime,menu.galleryFlyInterval,menu.tileCount(),
                    menu.tileColumns(),menu.tileRows(),menu.galleryRadius,
                    Flights::rotate(viewer,galleryYaw),Flights::rotate(forward,galleryYaw));
            }
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_BLEND);
            for(int eye=0;eye<2;++eye) {
                glViewport(eye*1024,0,1024,768);
                glEnable(GL_SCISSOR_TEST);
                glScissor(eye*1024,0,1024,768);
                glClearColor(0.045f,0.038f,0.08f,1.f);
                glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
                glDisable(GL_SCISSOR_TEST);
                const float eyeSign=eye==0?-1.f:1.f;
                // Both controllers have independent visible pointers.
                if(page==vrui::Page::Sphere && sphereFrame && eye==0)
                    updateGalleryVideos(env,activity);
                if(page==vrui::Page::Sphere && sphereFrame){
                    const auto& view=sceneViews[eye];
                    const float quaternion[]={view.pose.orientation.x,
                        view.pose.orientation.y,view.pose.orientation.z,
                        view.pose.orientation.w};
                    const float tangents[]={std::tan(view.fov.angleLeft),
                        std::tan(view.fov.angleRight),std::tan(view.fov.angleDown),
                        std::tan(view.fov.angleUp)};
                    float cx=view.pose.position.x+galleryX;
                    float cz=view.pose.position.z+galleryZ;
                    const float total=std::hypot(cx,cz);
                    const float eyeLimit=menu.galleryRadius-.25f;
                    if(total>eyeLimit){cx*=eyeLimit/total;cz*=eyeLimit/total;}
                    const float camera[]={
                        cx,std::clamp(view.pose.position.y+galleryY,-2.35f,2.35f),cz};
                    menu.drawSphere(quaternion,tangents,eyeSign,camera,galleryYaw);
                }else{
                    menu.draw(page,hovered,pointerX,pointerY,pointer);
                }
            }
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            glFlush();
            XrSwapchainImageReleaseInfo release{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
            check(xrReleaseSwapchainImage(r.swapchain,&release),"release image");
            for(int eye=0;eye<2;++eye) {
                auto& quad=quads[eye];
                quad.space=r.space;
                quad.eyeVisibility=eye==0?XR_EYE_VISIBILITY_LEFT:XR_EYE_VISIBILITY_RIGHT;
                quad.pose.orientation.z=std::sin(panelAngle*0.5f);
                quad.pose.orientation.w=std::cos(panelAngle*0.5f);
                quad.pose.position=panelPosition;
                quad.size={1.45f*panelScale,1.08f*panelScale};
                quad.subImage.swapchain=r.swapchain;
                quad.subImage.imageRect.offset={eye*1024,0};
                quad.subImage.imageRect.extent={1024,768};
            }
            layerCount=2;
            if(page==vrui::Page::Sphere&&sphereFrame){
                projection.space=r.space;
                projection.viewCount=2;
                projection.views=projectionViews;
                for(int eye=0;eye<2;++eye){
                    projectionViews[eye].pose=sceneViews[eye].pose;
                    projectionViews[eye].fov=sceneViews[eye].fov;
                    projectionViews[eye].subImage.swapchain=r.swapchain;
                    projectionViews[eye].subImage.imageRect.offset={eye*1024,0};
                    projectionViews[eye].subImage.imageRect.extent={1024,768};
                }
                layers[0]=reinterpret_cast<const XrCompositionLayerBaseHeader*>(
                    &projection);
                layerCount=1;
            }
        }
        XrFrameEndInfo end{XR_TYPE_FRAME_END_INFO};
        end.displayTime = frameState.predictedDisplayTime;
        end.environmentBlendMode = XR_ENVIRONMENT_BLEND_MODE_OPAQUE;
        end.layerCount = layerCount;
        end.layers = layerCount ? layers : nullptr;
        check(xrEndFrame(r.session, &end), "xrEndFrame");
    }
    if (running) xrRequestExitSession(r.session);
    log("OpenXR session stopped");
}
} // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_cosmerearchives_androidimageeditor_VrActivity_runNative(JNIEnv* env, jobject activity) {
    stopRequested.store(false);
    try { run(env, activity); }
    catch (const char* message) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "OpenXR startup/render error: %s", message);
    }
}
extern "C" JNIEXPORT void JNICALL
Java_com_cosmerearchives_androidimageeditor_VrActivity_requestNativeStop(JNIEnv*, jobject) {
    stopRequested.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_cosmerearchives_androidimageeditor_VrActivity_reportVrUpdateStatus(
        JNIEnv*,jobject,jint state,jint percent) {
    vrUpdateState.store(static_cast<int>(state));
    vrUpdatePercent.store(std::max(0,std::min(100,static_cast<int>(percent))));
}

extern "C" JNIEXPORT void JNICALL
Java_com_cosmerearchives_androidimageeditor_VrActivity_reportBatchStatus(
        JNIEnv*,jobject,jint state,jint progress,jint count){
    batchState.store(static_cast<int>(state));
    batchPercent.store(std::clamp(static_cast<int>(progress),0,100));
    batchCount.store(std::max(0,static_cast<int>(count)));
}
extern "C" JNIEXPORT void JNICALL
Java_com_cosmerearchives_androidimageeditor_VrActivity_notifyBatchGalleryReady(
        JNIEnv*,jobject,jint mode){
    if(mode>=1&&mode<=3)batchReadyMode.store(static_cast<int>(mode));
}
