#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <queue>
#include <limits>
#include <vector>
#include <string>
#include <GLES3/gl3.h>
#ifndef GL_TEXTURE_EXTERNAL_OES
#define GL_TEXTURE_EXTERNAL_OES 0x8D65
#endif
#include <android/log.h>

// Small self-contained OpenGL ES menu renderer, no web/assets/font dependencies.
// Vertices are batched rather than issuing a draw call for each glyph.
namespace vrui {
constexpr int W=1024, H=768;
struct Color {float r,g,b;};
constexpr Color white{0.96f,0.95f,1.0f}, muted{0.67f,0.63f,0.76f},
    purple{0.34f,0.22f,0.52f}, purpleHover{0.52f,0.36f,0.76f},
    panel{0.095f,0.075f,0.14f}, button{0.17f,0.14f,0.25f};
enum class Page {Gallery, GallerySettings, Sphere};
inline void box(std::vector<float>& vertices,float x,float y,float w,float h,Color c) {
    float a[6][2]={{x,y},{x+w,y},{x,y+h},{x+w,y},{x+w,y+h},{x,y+h}};
    for(auto& p:a) {vertices.push_back(p[0]);vertices.push_back(p[1]);
        vertices.push_back(c.r);vertices.push_back(c.g);vertices.push_back(c.b);}
}
inline std::array<uint8_t,7> glyph(char ch) {
    // 5x7 uppercase bitmap. Non-essential punctuation falls back to a space.
    switch(ch) {
    case 'A':return {14,17,17,31,17,17,17};
    case 'B':return {30,17,17,30,17,17,30};
    case 'C':return {14,17,16,16,16,17,14};
    case 'D':return {30,17,17,17,17,17,30};
    case 'E':return {31,16,16,30,16,16,31};
    case 'F':return {31,16,16,30,16,16,16};
    case 'G':return {14,17,16,23,17,17,14};
    case 'H':return {17,17,17,31,17,17,17};
    case 'I':return {31,4,4,4,4,4,31};
    case 'J':return {7,2,2,2,18,18,12};
    case 'K':return {17,18,20,24,20,18,17};
    case 'L':return {16,16,16,16,16,16,31};
    case 'M':return {17,27,21,21,17,17,17};
    case 'N':return {17,25,21,19,17,17,17};
    case 'O':return {14,17,17,17,17,17,14};
    case 'P':return {30,17,17,30,16,16,16};
    case 'Q':return {14,17,17,17,21,18,13};
    case 'R':return {30,17,17,30,20,18,17};
    case 'S':return {15,16,16,14,1,1,30};
    case 'T':return {31,4,4,4,4,4,4};
    case 'U':return {17,17,17,17,17,17,14};
    case 'V':return {17,17,17,17,17,10,4};
    case 'W':return {17,17,17,21,21,21,10};
    case 'X':return {17,17,10,4,10,17,17};
    case 'Y':return {17,17,10,4,4,4,4};
    case 'Z':return {31,1,2,4,8,16,31};
    case '0':return {14,17,19,21,25,17,14};
    case '1':return {4,12,4,4,4,4,14};
    case '2':return {14,17,1,2,4,8,31};
    case '3':return {30,1,1,14,1,1,30};
    case '4':return {2,6,10,18,31,2,2};
    case '5':return {31,16,30,1,1,17,14};
    case '6':return {6,8,16,30,17,17,14};
    case '7':return {31,1,2,4,8,8,8};
    case '8':return {14,17,17,14,17,17,14};
    case '9':return {14,17,17,15,1,2,12};
    case ':':return {0,4,4,0,4,4,0};
    case '.':return {0,0,0,0,0,12,12};
    case '-':return {0,0,0,31,0,0,0};
    default:return {0,0,0,0,0,0,0};
    }
}
inline void label(std::vector<float>& v,const char* s,int x,int y,int scale,Color color) {
    for (int k=0;s[k];++k) {
        unsigned char ch=static_cast<unsigned char>(s[k]);
        if(ch>='a'&&ch<='z') ch-=32;
        const auto rows=glyph(static_cast<char>(ch));
        for(int row=0;row<7;++row)
            for(int col=0;col<5;++col)
                if(rows[row]&(1<<(4-col)))
                    box(v,float(x+k*6*scale+col*scale),float(y+(6-row)*scale),
                        float(scale),float(scale),color);
    }
}
inline int buttonAt(Page page,float x,float y) {
    if(x<170||x>854) return -1;
    if(page==Page::GallerySettings){
        if(y>=590&&y<=638)return x<512?160:161;
        if(y>=505&&y<=553)return x<512?162:163;
        if(y>=420&&y<=468)return x<512?164:165;
        if(y>=335&&y<=383)return x<512?166:167;
        if(y>=250&&y<=298)return x<512?168:169;
        if(y>=165&&y<=213)return x<512?170:171;
        if(y>=72&&y<=132)return 3;
        return -1;
    }
    if(page==Page::Gallery){
        if(y>=200&&y<=250)return 156;
        if(y>=580&&y<=660)return x<512?150:153;
        if(y>=470&&y<=550)return x<512?157:158;
        if(y>=360&&y<=440)return x<512?154:155;
        if(y>=265&&y<=340)return x<512?173:11;
        // No separate large-gallery confirmation button.
        if(y>=140&&y<=190)return x<512?159:172;
        return -1;
    }
    return -1;
}
struct Renderer {
    GLuint program=0,vao=0,vbo=0,photoVao=0,photoVbo=0,
           sphereProgram=0,sphereTexture=0,sphereDepthTexture=0;
    bool galleryAvailable() const {return sphereProgram!=0;}
    int batchState=0,batchProgress=0,batchCount=0;
    int galleryTheme=0; // 0 museum, 1 club, 2 tiki, 3 fire, 4 dungeon, 5 trees
    float galleryRadius=3.f;
    bool galleryDetail=true;
    GLuint videoTextures[6]{};
    std::array<GLint,96> videoTileSlots{};
    int gallerySpacing=2,galleryDensity=3,galleryMultiplier=1;
    int galleryFlyInterval=24,galleryFlyOpacity=100;
    bool poolActive=false;
    bool galleryResetConfirm=false;
    // Optional glTF mesh pass, initialized only when a cylinder is opened.
    GLuint environmentProgram=0,environmentVao=0,environmentVbo=0,environmentTexture=0;
    GLuint environmentMaterialMaps[3]{};
    GLsizei environmentVertices=0;
    // Independently authored, externally sourced chair asset (Museum only).
    GLuint chairVao=0,chairVbo=0,chairMaps[4]{};
    GLsizei chairVertices=0;
    bool chairAttempted=false;
    bool environmentAttempted=false;
    int environmentTheme=-1;
    void resetEnvironmentScene(int theme){
        if(environmentTheme==theme)return;
        environmentTheme=theme;
        environmentAttempted=false;
        environmentVertices=0;
        if(environmentTexture){
            glDeleteTextures(1,&environmentTexture);
            environmentTexture=0;
        }
        glDeleteTextures(3,environmentMaterialMaps);
        for(auto& texture:environmentMaterialMaps)texture=0;
    }
    bool uploadEnvironmentMesh(const std::vector<float>& vertices){
        if(vertices.empty()||vertices.size()%20!=0||vertices.size()>3600000)
            return false;
        if(!environmentProgram){
            const char* vs=R"(#version 300 es
            precision highp float;
            layout(location=0) in vec3 position;
            layout(location=1) in vec3 baseColor;
            layout(location=2) in vec2 texcoord;
            layout(location=3) in vec3 meshNormal;
            layout(location=4) in vec4 detailAnchor;
            layout(location=5) in vec2 metalRough;
            layout(location=6) in vec3 emissive;
            uniform vec4 orientation;
            uniform vec3 cameraPosition;
            uniform vec4 fovTangent;
            uniform float galleryYaw;
            out vec3 surfaceColor;
            out vec2 surfaceUV;
            out vec3 surfaceNormal;
            out vec2 surfaceMetalRough;
            out vec3 surfaceEmissive;
            out vec3 surfaceWorldPosition;
            vec3 quat(vec3 v,vec4 q){
                vec3 t=2.0*cross(q.xyz,v);
                return v+q.w*t+cross(q.xyz,t);
            }
            vec3 spin(vec3 v,float a){
                float c=cos(a),s=sin(a);
                return vec3(c*v.x-s*v.z,v.y,s*v.x+c*v.z);
            }
            void main(){
                vec3 local=spin(position,-galleryYaw)-cameraPosition;
                vec3 view=quat(local,vec4(-orientation.xyz,orientation.w));
                float depth=max(.001,-view.z);
                float l=fovTangent.x,r=fovTangent.y;
                float bottom=fovTangent.z,top=fovTangent.w;
                float px=2.0*(view.x/depth-l)/(r-l)-1.0;
                float py=2.0*(view.y/depth-bottom)/(top-bottom)-1.0;
                float nearPlane=.05,farPlane=40.0;
                float clipZ=(farPlane+nearPlane)/(nearPlane-farPlane)*view.z+
                    2.0*farPlane*nearPlane/(nearPlane-farPlane);
                gl_Position=vec4(px*depth,py*depth,clipZ,depth);
                // Structural meshes have threshold 0 and always remain.
                // Hide distant decorative mesh rasterization in both eyes.
                if(detailAnchor.w>0.0 &&
                   distance(cameraPosition,spin(detailAnchor.xyz,-galleryYaw))>
                       detailAnchor.w)
                    gl_Position=vec4(2.0,2.0,2.0,1.0);
                surfaceColor=baseColor;
                surfaceUV=texcoord;
                surfaceNormal=meshNormal;
                surfaceMetalRough=metalRough;
                surfaceEmissive=emissive;
                surfaceWorldPosition=position;
            })";
            const char* fs=R"(#version 300 es
            precision highp float;
            in vec3 surfaceColor;
            in vec2 surfaceUV;
            in vec3 surfaceNormal;
            in vec2 surfaceMetalRough;
            in vec3 surfaceEmissive;
            in vec3 surfaceWorldPosition;
            uniform vec3 worldEye;
            uniform sampler2D baseTexture;
            uniform int hasTexture;
            uniform sampler2D normalTexture;
            uniform sampler2D ormTexture;
            uniform sampler2D emissiveTexture;
            uniform ivec3 hasMaterialMap;
            out vec4 frag;
            void main(){
                vec3 tint=surfaceColor;
                // The authored PNG supplies surface detail; glTF color keeps
                // material identity for gold accents and stone.
                vec3 detail=hasTexture==1?texture(baseTexture,surfaceUV).rgb:
                    vec3(1.0);
                // Lightweight GGX microfacet lighting with Schlick Fresnel,
                // glTF metallic/roughness factors and explicit emissive color.
                vec3 albedo=pow(max(tint*detail,vec3(0.0)),vec3(2.2));
                vec3 packed=hasMaterialMap.y==1?
                    texture(ormTexture,surfaceUV).rgb:vec3(1.0);
                float occlusion=packed.r;
                float metal=clamp(surfaceMetalRough.x*packed.b,0.0,1.0);
                float rough=max(.08,clamp(surfaceMetalRough.y*packed.g,0.0,1.0));
                vec3 n=normalize(surfaceNormal);
                if(hasMaterialMap.x==1){
                    vec3 texNormal=texture(normalTexture,surfaceUV).xyz*2.0-1.0;
                    vec3 dp1=dFdx(surfaceWorldPosition),dp2=dFdy(surfaceWorldPosition);
                    vec2 duv1=dFdx(surfaceUV),duv2=dFdy(surfaceUV);
                    vec3 tangent=dp1*duv2.y-dp2*duv1.y;
                    tangent=normalize(tangent-n*dot(n,tangent)+vec3(.00001));
                    vec3 bitangent=normalize(cross(n,tangent));
                    if(duv1.x*duv2.y-duv1.y*duv2.x<0.0)
                        bitangent=-bitangent;
                    n=normalize(mat3(tangent,bitangent,n)*texNormal);
                }
                vec3 v=normalize(worldEye-surfaceWorldPosition+vec3(0.0001));
                vec3 f0=mix(vec3(.04),albedo,metal);
                vec3 lit=albedo*(1.0-metal)*.14*occlusion;
                vec3 lightDir[2]=vec3[2](
                    normalize(vec3(.65,.85,.45)),
                    normalize(vec3(-.65,.45,-.35)));
                vec3 lightColor[2]=vec3[2](
                    vec3(1.05,.87,.72),vec3(.55,.60,.74));
                for(int i=0;i<2;i++){
                    vec3 l=lightDir[i],h=normalize(v+l);
                    float ndl=max(dot(n,l),0.0),ndv=max(dot(n,v),.02);
                    float ndh=max(dot(n,h),0.0),vdh=max(dot(v,h),0.0);
                    float a=rough*rough,a2=a*a;
                    float den=ndh*ndh*(a2-1.0)+1.0;
                    float d=a2/(3.14159265*den*den+.0001);
                    float k=(rough+1.0)*(rough+1.0)/8.0;
                    float g=ndl/(ndl*(1.0-k)+k)*
                        ndv/(ndv*(1.0-k)+k);
                    vec3 fresnel=f0+(1.0-f0)*pow(1.0-vdh,5.0);
                    vec3 spec=d*g*fresnel/(4.0*ndl*ndv+.001);
                    vec3 diffuse=(1.0-fresnel)*(1.0-metal)*albedo/3.14159265;
                    lit+=(diffuse+spec)*lightColor[i]*ndl;
                }
                lit+=surfaceEmissive*
                    (hasMaterialMap.z==1?texture(emissiveTexture,surfaceUV).rgb:vec3(1.0));
                frag=vec4(pow(max(lit,vec3(0.0)),vec3(1.0/2.2)),1.0);
            })";
            GLuint vert=shader(GL_VERTEX_SHADER,vs),frag=shader(GL_FRAGMENT_SHADER,fs);
            if(vert&&frag){
                GLuint candidate=glCreateProgram();
                glAttachShader(candidate,vert);glAttachShader(candidate,frag);
                glLinkProgram(candidate);
                GLint ok=0;glGetProgramiv(candidate,GL_LINK_STATUS,&ok);
                if(ok)environmentProgram=candidate;
                else glDeleteProgram(candidate);
            }
            if(vert)glDeleteShader(vert);
            if(frag)glDeleteShader(frag);
            if(!environmentProgram)return false;
        }
        if(!environmentVao)glGenVertexArrays(1,&environmentVao);
        if(!environmentVbo)glGenBuffers(1,&environmentVbo);
        glBindVertexArray(environmentVao);
        glBindBuffer(GL_ARRAY_BUFFER,environmentVbo);
        glBufferData(GL_ARRAY_BUFFER,vertices.size()*sizeof(float),vertices.data(),GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0,3,GL_FLOAT,GL_FALSE,20*sizeof(float),(void*)0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1,3,GL_FLOAT,GL_FALSE,20*sizeof(float),
            reinterpret_cast<void*>(3*sizeof(float)));
        glEnableVertexAttribArray(2);
        glVertexAttribPointer(2,2,GL_FLOAT,GL_FALSE,20*sizeof(float),
            reinterpret_cast<void*>(6*sizeof(float)));
        glEnableVertexAttribArray(3);
        glVertexAttribPointer(3,3,GL_FLOAT,GL_FALSE,20*sizeof(float),
            reinterpret_cast<void*>(8*sizeof(float)));
        glEnableVertexAttribArray(4);
        glVertexAttribPointer(4,4,GL_FLOAT,GL_FALSE,20*sizeof(float),
            reinterpret_cast<void*>(11*sizeof(float)));
        glEnableVertexAttribArray(5);
        glVertexAttribPointer(5,2,GL_FLOAT,GL_FALSE,20*sizeof(float),
            reinterpret_cast<void*>(15*sizeof(float)));
        glEnableVertexAttribArray(6);
        glVertexAttribPointer(6,3,GL_FLOAT,GL_FALSE,20*sizeof(float),
            reinterpret_cast<void*>(17*sizeof(float)));
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER,0);
        environmentVertices=static_cast<GLsizei>(vertices.size()/20);
        return true;
    }
    bool uploadEnvironmentTexture(const std::vector<uint8_t>& rgba,int width,int height){
        if(width<1||height<1||width>512||height>512||
           rgba.size()!=size_t(width)*height*4u)return false;
        if(!environmentTexture)glGenTextures(1,&environmentTexture);
        if(!environmentTexture)return false;
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D,environmentTexture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_REPEAT);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,width,height,0,GL_RGBA,
            GL_UNSIGNED_BYTE,rgba.data());
        glBindTexture(GL_TEXTURE_2D,0);
        glActiveTexture(GL_TEXTURE0);
        return glGetError()==GL_NO_ERROR;
    }
    bool uploadEnvironmentMaterialMap(const std::vector<uint8_t>& rgba,
                                      int width,int height,int slot){
        if(slot<1||slot>3||width<1||height<1||width>512||height>512||
           rgba.size()!=size_t(width)*height*4u)return false;
        GLuint& texture=environmentMaterialMaps[slot-1];
        if(!texture)glGenTextures(1,&texture);
        if(!texture)return false;
        glActiveTexture(GL_TEXTURE2+slot);
        glBindTexture(GL_TEXTURE_2D,texture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_REPEAT);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,width,height,0,GL_RGBA,
            GL_UNSIGNED_BYTE,rgba.data());
        glBindTexture(GL_TEXTURE_2D,0);
        glActiveTexture(GL_TEXTURE0);
        return glGetError()==GL_NO_ERROR;
    }
    bool uploadChairMesh(const std::vector<float>& vertices){
        GLuint oldVao=environmentVao,oldVbo=environmentVbo;
        GLsizei oldVertices=environmentVertices;
        environmentVao=chairVao;environmentVbo=chairVbo;
        bool okay=uploadEnvironmentMesh(vertices);
        chairVao=environmentVao;chairVbo=environmentVbo;
        chairVertices=okay?environmentVertices:0;
        environmentVao=oldVao;environmentVbo=oldVbo;
        environmentVertices=oldVertices;
        return okay;
    }
    bool uploadChairMap(const std::vector<uint8_t>& rgba,int w,int h,int slot){
        if(slot<0||slot>3)return false;
        bool okay=false;
        if(slot==0){
            GLuint old=environmentTexture;
            environmentTexture=chairMaps[0];
            okay=uploadEnvironmentTexture(rgba,w,h);
            chairMaps[0]=environmentTexture;
            environmentTexture=old;
        }else{
            GLuint old=environmentMaterialMaps[slot-1];
            environmentMaterialMaps[slot-1]=chairMaps[slot];
            okay=uploadEnvironmentMaterialMap(rgba,w,h,slot);
            chairMaps[slot]=environmentMaterialMaps[slot-1];
            environmentMaterialMaps[slot-1]=old;
        }
        return okay;
    }
    void drawChair(const float* q,const float* tanFov,const float* camera,
                   float yaw){
        if(galleryTheme!=0||!chairVertices||!chairMaps[0])return;
        GLuint oldVao=environmentVao,oldTexture=environmentTexture;
        GLuint oldMaps[3]{environmentMaterialMaps[0],
            environmentMaterialMaps[1],environmentMaterialMaps[2]};
        GLsizei oldVertices=environmentVertices;
        environmentVao=chairVao;environmentVertices=chairVertices;
        environmentTexture=chairMaps[0];
        for(int i=0;i<3;i++)environmentMaterialMaps[i]=chairMaps[i+1];
        drawEnvironmentMesh(q,tanFov,camera,yaw);
        environmentVao=oldVao;environmentTexture=oldTexture;
        environmentVertices=oldVertices;
        for(int i=0;i<3;i++)environmentMaterialMaps[i]=oldMaps[i];
    }
    void drawEnvironmentMesh(const float* q,const float* tanFov,const float* camera,
                        float yaw){
        if(!environmentProgram||environmentVertices<=0||!galleryDetail||
           galleryTheme!=environmentTheme)return;
        glUseProgram(environmentProgram);
        glUniform1i(glGetUniformLocation(environmentProgram,"normalTexture"),3);
        glUniform1i(glGetUniformLocation(environmentProgram,"ormTexture"),4);
        glUniform1i(glGetUniformLocation(environmentProgram,"emissiveTexture"),5);
        const GLint presence[]={environmentMaterialMaps[0]?1:0,
            environmentMaterialMaps[1]?1:0,environmentMaterialMaps[2]?1:0};
        glUniform3iv(glGetUniformLocation(environmentProgram,"hasMaterialMap"),
            1,presence);
        for(int slot=0;slot<3;++slot){
            glActiveTexture(GL_TEXTURE3+slot);
            glBindTexture(GL_TEXTURE_2D,environmentMaterialMaps[slot]);
        }
        glUseProgram(environmentProgram);
        glUniform1i(glGetUniformLocation(environmentProgram,"baseTexture"),2);
        glUniform1i(glGetUniformLocation(environmentProgram,"hasTexture"),
            environmentTexture?1:0);
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D,environmentTexture);
        glUniform4fv(glGetUniformLocation(environmentProgram,"orientation"),1,q);
        glUniform4fv(glGetUniformLocation(environmentProgram,"fovTangent"),1,tanFov);
        glUniform3fv(glGetUniformLocation(environmentProgram,"cameraPosition"),1,camera);
        const float eyeWorld[]={camera[0],camera[1],camera[2]};
        glUniform3fv(glGetUniformLocation(environmentProgram,"worldEye"),1,eyeWorld);
        glUniform1f(glGetUniformLocation(environmentProgram,"galleryYaw"),yaw);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDepthMask(GL_TRUE);
        glBindVertexArray(environmentVao);
        glDrawArrays(GL_TRIANGLES,0,environmentVertices);
        glBindVertexArray(0);
        glDisable(GL_DEPTH_TEST);
        for(int slot=0;slot<3;++slot){
            glActiveTexture(GL_TEXTURE3+slot);
            glBindTexture(GL_TEXTURE_2D,0);
        }
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D,0);
        glActiveTexture(GL_TEXTURE0);
    }

    int updateState=0,updatePercent=0;
    static GLuint shader(GLenum type,const char* source) {
        GLuint s=glCreateShader(type);glShaderSource(s,1,&source,nullptr);
        glCompileShader(s);GLint good=0;glGetShaderiv(s,GL_COMPILE_STATUS,&good);
        if(!good){
            GLint length=0;glGetShaderiv(s,GL_INFO_LOG_LENGTH,&length);
            if(length>1){
                std::vector<char> info(size_t(length)+1,0);
                glGetShaderInfoLog(s,length,nullptr,info.data());
                __android_log_print(ANDROID_LOG_ERROR,"ImageEditorXR",
                    "OpenGL shader compile failure: %s",info.data());
            }
            glDeleteShader(s);return 0;
        }
        return s;
    }
    bool initialize(){
        const char* vs=R"(#version 300 es
            layout(location=0) in vec2 pos;
            layout(location=1) in vec3 colorIn;
            out vec3 colorOut;
            void main(){gl_Position=vec4(pos.x/512.0-1.0,pos.y/384.0-1.0,0.0,1.0);colorOut=colorIn;}
        )";
        const char* fs=R"(#version 300 es
            precision mediump float;
            in vec3 colorOut;
            out vec4 frag;
            void main(){frag=vec4(colorOut,1.0);}
        )";
        GLuint a=shader(GL_VERTEX_SHADER,vs),b=shader(GL_FRAGMENT_SHADER,fs);
        if(!a||!b)return false;
        program=glCreateProgram();glAttachShader(program,a);glAttachShader(program,b);
        glLinkProgram(program);glDeleteShader(a);glDeleteShader(b);
        GLint linked=0;glGetProgramiv(program,GL_LINK_STATUS,&linked);
        if(!linked)return false;
        glGenVertexArrays(1,&vao);glGenBuffers(1,&vbo);
        glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,vbo);
        glEnableVertexAttribArray(0);glVertexAttribPointer(0,2,GL_FLOAT,GL_FALSE,5*sizeof(float),nullptr);
        glEnableVertexAttribArray(1);glVertexAttribPointer(1,3,GL_FLOAT,GL_FALSE,5*sizeof(float),
            reinterpret_cast<const void*>(2*sizeof(float)));
        glBindVertexArray(0);
        glGenVertexArrays(1,&photoVao);
        glGenBuffers(1,&photoVbo);
        glBindVertexArray(photoVao);
        glBindBuffer(GL_ARRAY_BUFFER,photoVbo);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0,2,GL_FLOAT,GL_FALSE,4*sizeof(float),nullptr);
        glEnableVertexAttribArray(2);
        glVertexAttribPointer(2,2,GL_FLOAT,GL_FALSE,4*sizeof(float),
            reinterpret_cast<const void*>(2*sizeof(float)));
        glBindVertexArray(0);
        return true;
    }
    bool initializeGallery(){
        if(sphereProgram)return true;
        // Bounded cylindrical gallery: azimuth walls, planar ceiling/floor.
        const char* sphereFs=R"(#version 300 es
#extension GL_OES_EGL_image_external_essl3 : enable
precision highp float;
in vec2 uv;
uniform sampler2D panorama,panoDepth;
#ifdef GL_OES_EGL_image_external_essl3
uniform samplerExternalOES video0,video1,video2,video3,video4,video5;
#endif
uniform int tileVideoSlots[96];
uniform vec4 orientation,fovTangent;
uniform vec3 cameraPosition;
uniform float galleryYaw,eyeSign,styleScale,galleryRadius,galleryTime,flyOpacity;
uniform int styleInverted,galleryColumns,galleryRows,galleryTileCount,flyInterval;
out vec4 frag;
vec3 quat(vec3 v,vec4 q){
 vec3 t=2.0*cross(q.xyz,v);
 return v+q.w*t+cross(q.xyz,t);
}
vec3 spin(vec3 v,float a){
 float c=cos(a),s=sin(a);
 return vec3(c*v.x-s*v.z,v.y,s*v.x+c*v.z);
}
float hash13(vec3 p){
 p=fract(p*.1031);
 p+=dot(p,p.yzx+33.33);
 return fract((p.x+p.y)*p.z);
}
vec4 liveGalleryPixel(vec2 tc){
    if(tc.y<.25||tc.y>=.75)return vec4(0.);
    // Existing saved cylinders have transparent caps. New ones use all rows.
    ivec2 dimensions=textureSize(panorama,0);
    vec2 sampleUV=tc;
    if(dimensions.x==4*dimensions.y)sampleUV.y=(tc.y-.25)*2.;
    vec4 still=texture(panorama,sampleUV);
    int col=clamp(int(floor(tc.x*float(galleryColumns))),0,galleryColumns-1);
    int row=clamp(int(floor((tc.y-.25)*2.*float(galleryRows))),0,galleryRows-1);
    int tile=row*galleryColumns+col;
    if(tile<0||tile>=galleryTileCount||tile>=96)return still;
    vec2 local=vec2(fract(tc.x*float(galleryColumns)),
                    fract((tc.y-.25)*2.*float(galleryRows)));
    // Android SurfaceTexture stores the video with a vertical origin.
    vec2 videoUV=vec2(local.x,1.-local.y);
    int slot=tileVideoSlots[tile];
#ifdef GL_OES_EGL_image_external_essl3
    if(slot==1)return vec4(texture(video0,videoUV).rgb,still.a);
    if(slot==2)return vec4(texture(video1,videoUV).rgb,still.a);
    if(slot==3)return vec4(texture(video2,videoUV).rgb,still.a);
    if(slot==4)return vec4(texture(video3,videoUV).rgb,still.a);
    if(slot==5)return vec4(texture(video4,videoUV).rgb,still.a);
    if(slot==6)return vec4(texture(video5,videoUV).rgb,still.a);
#endif
    return still;
}
vec3 quietStars(vec3 direction){
 float horizon=clamp(direction.y*.5+.5,0.,1.);
 vec3 sky=mix(vec3(.006,.008,.022),vec3(.010,.014,.031),horizon);
 vec3 cell=floor(direction*225.);
 vec3 f=fract(direction*225.)-.5;
 float chance=hash13(cell);
 float point=1.-smoothstep(.045,.15,length(f));
 float bright=step(.9945,chance)*point;
 float tint=hash13(cell+23.7);
 vec3 star=mix(vec3(.40,.52,.77),vec3(.86,.89,.96),tint);
 sky+=star*bright*(.25+.50*hash13(cell+17.));
 vec3 farCell=floor(direction*87.);
 vec3 ff=fract(direction*87.)-.5;
 float small=step(.990,hash13(farCell))*
             (1.-smoothstep(.03,.12,length(ff)));
 sky+=vec3(.19,.24,.39)*small*.23;
 return sky;
}
void main(){
 vec3 ray=normalize(vec3(mix(fovTangent.x,fovTangent.y,uv.x),
                          mix(fovTangent.z,fovTangent.w,uv.y),-1.));
 ray=spin(normalize(quat(ray,orientation)),galleryYaw);
 vec3 eye=spin(cameraPosition,galleryYaw);
 vec3 sky=quietStars(ray);
 float radius=galleryRadius;
 float halfHeight=2.7;
 float t=1e8;
 int face=0;
 float a=dot(ray.xz,ray.xz);
 float b=2.*dot(eye.xz,ray.xz);
 float c=dot(eye.xz,eye.xz)-radius*radius;
 float discriminant=b*b-4.*a*c;
 if(a>1e-6&&discriminant>=0.){
     float side=(-b+sqrt(discriminant))/(2.*a);
     if(side>0.&&abs(eye.y+side*ray.y)<=halfHeight)t=side;
 }
 if(abs(ray.y)>1e-6){
     float y=ray.y>0.?halfHeight:-halfHeight;
     float cap=(y-eye.y)/ray.y;
     vec3 p=eye+ray*cap;
     if(cap>0.&&cap<t&&dot(p.xz,p.xz)<=radius*radius){
         t=cap;
         face=ray.y>0.?1:2;
     }
 }
 if(t>=1e8){frag=vec4(sky,1.);return;}
 vec3 hit=eye+ray*t;
 vec2 texcoord;
 if(face==0){
     texcoord=vec2(fract(.5+atan(hit.x,-hit.z)/6.2831853),
                   .25+.5*(halfHeight-hit.y)/(2.*halfHeight));
 }else{
     vec2 capUv=clamp(hit.xz/(2.*radius)+.5,.001,.999);
     texcoord=vec2(.5+(capUv.x-.5)*.125,
                   face==1?.25*capUv.y:.75+.25*capUv.y);
 }
 float depth=texture(panoDepth,texcoord).r;
 if(styleInverted==1)depth=1.-depth;
 texcoord.x=clamp(texcoord.x+
                 eyeSign*styleScale*(depth-.5)*.0025,.0005,.9995);
 vec4 photo=liveGalleryPixel(texcoord);
 vec3 color=mix(sky,photo.rgb,photo.a);
 // Every 24 seconds, gently send one randomly selected photograph from the
 // sphere toward the gallery origin and directly through the viewpoint.
 // Both eyes intersect the same world-space image plane for stereo motion.
 float period=float(max(1,flyInterval));
 float cycle=floor(galleryTime/period);
 float phase=mod(galleryTime,period);
 float duration=min(9.,period*.70);
 float begin=period-duration;
 if(flyInterval>0 && phase>=begin && galleryTileCount>0){
     float progress=(phase-begin)/duration;
     progress=progress*progress*(3.-2.*progress);
     float angle=6.2831853*hash13(vec3(cycle+13.,2.,7.));
     vec3 axis=vec3(sin(angle),0.,cos(angle));
     vec3 tangent=vec3(cos(angle),0.,-sin(angle));
     float planeDistance=mix(radius-.65,-.85,progress);
     float toward=dot(ray,axis);
     if(abs(toward)>.0001){
         float flyT=(planeDistance-dot(eye,axis))/toward;
         if(flyT>.005 && flyT<t){
             vec3 onPlane=eye+ray*flyT;
             float u=dot(onPlane,tangent)/1.0+.5;
             float v=(onPlane.y-.05)/.78+.5;
             if(u>=.0&&u<=1.&&v>=.0&&v<=1.){
                 int index=int(floor(hash13(vec3(cycle+3.,13.,4.))*
                               float(galleryTileCount)));
                 index=clamp(index,0,galleryTileCount-1);
                 int column=index%galleryColumns,row=index/galleryColumns;
                 vec2 flyingUv=vec2((float(column)+u)/float(galleryColumns),
                     .25+.50*(float(row)+v)/float(galleryRows));
                 vec4 flying=liveGalleryPixel(flyingUv);
                 color=mix(color,flying.rgb,flying.a*flyOpacity);
             }
         }
     }
 }
 frag=vec4(color,1.);
}
)";
        // Keep the regular VR home/editor operational if this optional renderer
        // fails to compile on a particular Quest graphics driver.
        GLuint sf=shader(GL_FRAGMENT_SHADER,sphereFs);
        const char* galleryVs=R"(#version 300 es
            layout(location=0) in vec2 pos;
            layout(location=2) in vec2 texCoord;
            out vec2 uv;
            void main(){
                gl_Position=vec4(pos.x/512.0-1.0,pos.y/384.0-1.0,0.0,1.0);
                uv=texCoord;
            }
        )";
        GLuint sv=shader(GL_VERTEX_SHADER,galleryVs);
        if(sf&&sv){
            sphereProgram=glCreateProgram();
            glAttachShader(sphereProgram,sv);
            glAttachShader(sphereProgram,sf);
            glLinkProgram(sphereProgram);
            GLint sphereOk=0;
            glGetProgramiv(sphereProgram,GL_LINK_STATUS,&sphereOk);
            if(!sphereOk){
                GLint length=0;
                glGetProgramiv(sphereProgram,GL_INFO_LOG_LENGTH,&length);
                if(length>1){
                    std::vector<char> info(size_t(length)+1,0);
                    glGetProgramInfoLog(sphereProgram,length,nullptr,info.data());
                    __android_log_print(ANDROID_LOG_ERROR,"ImageEditorXR",
                                      "Cylinder shader link: %s",info.data());
                }
                glDeleteProgram(sphereProgram);
                sphereProgram=0;
            }
        }
        if(sf)glDeleteShader(sf);
        if(sv)glDeleteShader(sv);
        if(!sphereProgram)
            __android_log_print(ANDROID_LOG_ERROR,"ImageEditorXR",
                "Cylinder renderer unavailable: stable VR editor remains enabled");
        return sphereProgram!=0;
    }
    void uploadSphere(const std::vector<uint8_t>& rgba,int width,int height){
        if(width<1||height<1||(width>4096 && !(width==5760 && height==1440))||height>4096||
           rgba.size()!=size_t(width)*height*4u)return;
        if(sphereTexture)glDeleteTextures(1,&sphereTexture);
        glGenTextures(1,&sphereTexture);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,sphereTexture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,width,height,0,GL_RGBA,
                     GL_UNSIGNED_BYTE,rgba.data());
        glBindTexture(GL_TEXTURE_2D,0);
    }
    void uploadSphereDepth(const std::vector<uint8_t>& rgba,int width,int height){
        if(width<1||height<1||rgba.size()!=size_t(width)*height*4u)return;
        std::vector<uint8_t> gray(size_t(width)*height);
        for(size_t i=0;i<gray.size();++i)gray[i]=rgba[i*4];
        if(sphereDepthTexture)glDeleteTextures(1,&sphereDepthTexture);
        glGenTextures(1,&sphereDepthTexture);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D,sphereDepthTexture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        glTexImage2D(GL_TEXTURE_2D,0,GL_R8,width,height,0,GL_RED,
                     GL_UNSIGNED_BYTE,gray.data());
        glBindTexture(GL_TEXTURE_2D,0);
        glActiveTexture(GL_TEXTURE0);
    }
    void setVideoTileSlots(const std::vector<int>& slots){
        videoTileSlots.fill(0);
        for(size_t i=0;i<std::min(slots.size(),videoTileSlots.size());i++)
            videoTileSlots[i]=std::clamp(slots[i],0,6);
    }
    void createVideoTextures(){
        if(videoTextures[0])return;
        glGenTextures(6,videoTextures);
        for(GLuint texture:videoTextures){
            glBindTexture(GL_TEXTURE_EXTERNAL_OES,texture);
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        }
        glBindTexture(GL_TEXTURE_EXTERNAL_OES,0);
    }
    void clearVideoTextures(){
        videoTileSlots.fill(0);
        if(videoTextures[0]){
            glDeleteTextures(6,videoTextures);
            for(auto& texture:videoTextures)texture=0;
        }
    }
    void drawSphere(const float* quaternion,const float* tanFov,float eyeSign,
                    const float* cameraPosition,float galleryYaw,float elapsed){
        if(!sphereTexture||!sphereProgram)return;
        const float vertices[]={
            0.f,0.f,0.f,0.f,1024.f,0.f,1.f,0.f,0.f,768.f,0.f,1.f,
            1024.f,0.f,1.f,0.f,1024.f,768.f,1.f,1.f,0.f,768.f,0.f,1.f
        };
        glUseProgram(sphereProgram);
        glUniform1i(glGetUniformLocation(sphereProgram,"panorama"),0);
        glUniform1i(glGetUniformLocation(sphereProgram,"panoDepth"),1);
        glUniform1i(glGetUniformLocation(sphereProgram,"video0"),2);
        glUniform1i(glGetUniformLocation(sphereProgram,"video1"),3);
        glUniform1i(glGetUniformLocation(sphereProgram,"video2"),4);
        glUniform1i(glGetUniformLocation(sphereProgram,"video3"),5);
        glUniform1i(glGetUniformLocation(sphereProgram,"video4"),6);
        glUniform1i(glGetUniformLocation(sphereProgram,"video5"),7);
        glUniform1iv(glGetUniformLocation(sphereProgram,"tileVideoSlots"),
                     96,videoTileSlots.data());
        glUniform4fv(glGetUniformLocation(sphereProgram,"orientation"),1,quaternion);
        glUniform4fv(glGetUniformLocation(sphereProgram,"fovTangent"),1,tanFov);
        glUniform1f(glGetUniformLocation(sphereProgram,"eyeSign"),eyeSign);
        glUniform3fv(glGetUniformLocation(sphereProgram,"cameraPosition"),1,cameraPosition);
        glUniform1f(glGetUniformLocation(sphereProgram,"galleryYaw"),galleryYaw);
        glUniform1f(glGetUniformLocation(sphereProgram,"galleryRadius"),galleryRadius);
        glUniform1i(glGetUniformLocation(sphereProgram,"flyInterval"),galleryFlyInterval);
        glUniform1f(glGetUniformLocation(sphereProgram,"flyOpacity"),
                    std::clamp(galleryFlyOpacity,10,100)/100.f);
        const int originals=std::max(0,batchCount);
        const int tiles=originals>0?
            std::max(originals,std::min(96,originals*std::clamp(galleryMultiplier,1,8))):0;
        const int columns=std::max(1,int(std::ceil(std::sqrt(
            float(std::max(1,tiles)*std::clamp(galleryDensity,1,6))))));
        const int rows=std::max(1,(tiles+columns-1)/columns);
        glUniform1i(glGetUniformLocation(sphereProgram,"galleryColumns"),columns);
        glUniform1i(glGetUniformLocation(sphereProgram,"galleryRows"),rows);
        glUniform1i(glGetUniformLocation(sphereProgram,"galleryTileCount"),tiles);
        glUniform1i(glGetUniformLocation(sphereProgram,"galleryTheme"),galleryTheme);
        glUniform1i(glGetUniformLocation(sphereProgram,"environmentDetail"),galleryDetail?1:0);
        glUniform1f(glGetUniformLocation(sphereProgram,"galleryTime"),elapsed);
        glUniform1f(glGetUniformLocation(sphereProgram,"styleScale"),
                    1.f);
        glUniform1i(glGetUniformLocation(sphereProgram,"styleInverted"),
                    0);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,sphereTexture);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D,sphereDepthTexture);
        glActiveTexture(GL_TEXTURE0);
        for(int slot=0;slot<6;slot++){
            glActiveTexture(GL_TEXTURE2+slot);
            glBindTexture(GL_TEXTURE_EXTERNAL_OES,videoTextures[slot]);
        }
        glActiveTexture(GL_TEXTURE0);
        glBindVertexArray(photoVao);
        glBindBuffer(GL_ARRAY_BUFFER,photoVbo);
        glBufferData(GL_ARRAY_BUFFER,sizeof(vertices),vertices,GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES,0,6);
        glBindVertexArray(0);
        glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,0);
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,0);
    }
    void draw(Page page,int hovered,float x,float y,bool pointer){
        std::vector<float> v;
        box(v,42,48,940,674,panel);
        if(page==Page::GallerySettings){
                const char* names[]={"PHOTO SPACING","COLUMN DENSITY",
                    "GALLERY MULTIPLIER","CYLINDER RADIUS",
                    "FLY-THROUGH EVERY","FLY-THROUGH OPACITY"};
                const int values[]={gallerySpacing,galleryDensity,galleryMultiplier,
                                    int(galleryRadius*100.f),galleryFlyInterval,
                                    galleryFlyOpacity};
                const int yy[]={590,505,420,335,250,165};
                for(int i=0;i<6;i++){
                    const int y=yy[i],id=160+i*2;
                    label(v,names[i],187,y+54,2,muted);
                    box(v,170,y,310,48,hovered==id?purpleHover:button);
                    box(v,544,y,310,48,hovered==id+1?purpleHover:button);
                    label(v,"-",306,y+12,3,white);
                    label(v,"+",683,y+12,3,white);
                    const std::string count=(i==4&&values[i]==0?
                        std::string("OFF"):std::to_string(values[i])+
                        (i==0||i==5?"%":i==2?"X":i==3?" CM":i==4?" SEC":""));
                    label(v,count.c_str(),490,y+12,2,white);
                }
                label(v,"NEW SETTINGS APPLY WHEN CYLINDER REOPENS",187,145,2,muted);
            } else if(page==Page::Gallery){
                const char* actions[]={poolActive?"MANAGE POOL":"ADD MEDIA","ENTER GALLERY",
                    "SAVE GALLERY","SAVED GALLERIES","EXPORT WALL","EXPORT CYLINDER"};
                const int ids[]={150,153,157,158,154,155};
                for(int i=0;i<6;i++){
                    const int x=i%2==0?170:524;
                    const int y=580-(i/2)*110;
                    box(v,float(x),float(y),330,80,hovered==ids[i]?purpleHover:i==1?purple:button);
                    label(v,actions[i],x+18,y+25,2,white);
                }
                box(v,170,265,330,75,hovered==173?purpleHover:button);
                label(v,"LIBRARY AND POOLS",188,290,2,white);
                box(v,524,265,330,75,hovered==11?purpleHover:button);
                label(v,"CHECK FOR UPDATES",545,310,2,white);
            switch(updateState) {
                case 1:label(v,"CHECKING",545,277,2,muted);break;
                case 2: {
                    const std::string status="DOWNLOAD "+std::to_string(updatePercent)+"%";
                    label(v,status.c_str(),545,277,2,muted);break;
                }
                case 3:label(v,"UP TO DATE",545,277,2,muted);break;
                case 4:label(v,"INSTALLER OPEN",545,277,2,muted);break;
                case 5:label(v,"UPDATE FAILED",545,277,2,muted);break;
                case 6:label(v,"ALLOW INSTALL",545,277,2,muted);break;
                default:break;
            }
                const std::string countText="MEDIA "+std::to_string(batchCount);
                label(v,countText.c_str(),180,700,2,muted);
                const char* state=batchState==1?"IMPORTING IMAGES":
                    batchState==3?"BUILDING GALLERY":
                    batchState==4?"GALLERY READY":

                    batchState==6?"BULK OPERATION FAILED":
                    batchState==7?"EXPORT - CHOOSE A DESTINATION":
                    batchState==8?"IMAGES IMPORTED":
                    batchState==9?"GALLERY RENDERER UNAVAILABLE":"READY";
                label(v,state,370,700,2,white);
                if(batchState==1||batchState==3||batchState==7){
                    box(v,180,674,655,12,{0.24f,0.20f,0.32f});
                    box(v,180,674,655.f*batchProgress/100.f,12,purpleHover);
                    const std::string percent=std::to_string(batchProgress)+"%";
                    label(v,percent.c_str(),782,689,2,muted);
                }
                if(poolActive){
                    label(v,"VIEWING A PUBLIC POOL",192,213,2,muted);
                }else{
                    box(v,170,200,684,50,hovered==156?purpleHover:button);
                    label(v,galleryResetConfirm?"CONFIRM RESET - EMPTY THIS GALLERY":
                        "RESET GALLERY - REMOVE IMPORTED MEDIA",192,213,2,white);
                }
                box(v,170,140,330,50,hovered==159?purpleHover:button);
                label(v,"GALLERY SETTINGS",185,153,2,white);
                box(v,524,140,330,50,hovered==172?purpleHover:button);
                label(v,poolActive?"CHANGE POOL":"IMPORT ZIP",576,153,2,white);
        }
        if(page==Page::GallerySettings){
            box(v,170,72,684,60,hovered==3?purpleHover:purple);
            label(v,"BACK",470,90,3,white);
        }
        if(pointer){
            box(v,x-10,y-3,20,6,white);
            box(v,x-3,y-10,6,20,white);
        }
        submitUi(v);
    }
    void submitUi(const std::vector<float>& triangles) {
        if(triangles.empty())return;
        glUseProgram(program);
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER,vbo);
        glBufferData(GL_ARRAY_BUFFER,triangles.size()*sizeof(float),
                     triangles.data(),GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES,0,static_cast<GLsizei>(triangles.size()/5));
        glBindVertexArray(0);
    }
    ~Renderer(){
        if(environmentTexture)glDeleteTextures(1,&environmentTexture);
        glDeleteTextures(3,environmentMaterialMaps);
        glDeleteTextures(4,chairMaps);
        if(chairVbo)glDeleteBuffers(1,&chairVbo);
        if(chairVao)glDeleteVertexArrays(1,&chairVao);
        if(environmentVbo)glDeleteBuffers(1,&environmentVbo);
        if(environmentVao)glDeleteVertexArrays(1,&environmentVao);
        if(environmentProgram)glDeleteProgram(environmentProgram);
        if(sphereTexture)glDeleteTextures(1,&sphereTexture);
        if(sphereDepthTexture)glDeleteTextures(1,&sphereDepthTexture);
        if(videoTextures[0])glDeleteTextures(6,videoTextures);
        if(sphereProgram)glDeleteProgram(sphereProgram);
        if(photoVbo)glDeleteBuffers(1,&photoVbo);
        if(photoVao)glDeleteVertexArrays(1,&photoVao);
        if(vbo)glDeleteBuffers(1,&vbo);if(vao)glDeleteVertexArrays(1,&vao);
        if(program)glDeleteProgram(program);}
};
} // namespace vrui
