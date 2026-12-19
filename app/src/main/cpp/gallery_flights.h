#pragma once
#include <algorithm>
#include <array>
#include <cmath>

namespace vrui {
struct GalleryFlights {
    struct Point { float x,y,z; };
    struct Launch {
        int index=-1;
        float start=0;
        Point from{},target{};
        float nx=0,nz=0;
    };
    static constexpr float duration=4.f;
    std::array<Launch,4> active{};
    std::array<float,16> centers{},sources{};
    int count=0;
    float next=0;

    static Point rotate(Point p,float yaw) {
        float c=std::cos(yaw),s=std::sin(yaw);
        return {c*p.x-s*p.z,p.y,s*p.x+c*p.z};
    }

    // Once per stereo frame. A launch snapshots the midpoint between the eyes
    // and the actual tile center. Subsequent headset motion moves only the camera.
    void update(float now,int interval,int tiles,int columns,int rows,float radius,
                Point viewer,Point forward) {
        count=0;
        if (interval<=0 || tiles<=0) return;
        if (next==0) next=std::min(2,interval);
        if (now>=next) {
            Launch launch;
            float best=-100;
            for (int i=0;i<tiles;i++) {
                float angle=6.2831853f*((float(i%columns)+.5f)/columns-.5f);
                float nx=std::sin(angle),nz=-std::cos(angle);
                Point from{radius*nx,5.4f*(.5f-(float(i/columns)+.5f)/rows),radius*nz};
                float x=from.x-viewer.x,y=from.y-viewer.y,z=from.z-viewer.z;
                float score=(x*forward.x+y*forward.y+z*forward.z)/std::sqrt(x*x+y*y+z*z);
                for (const Launch& old:active) if (i==old.index && now-old.start<duration)
                    score-=.5f*(duration-(now-old.start));
                if (score>best) {
                    launch={i,now,from,viewer,nx,nz};
                    best=score;
                }
            }
            for (int i=3;i>0;i--) active[i]=active[i-1];
            active[0]=launch;
            next=now+interval;
        }
        for (const Launch& flight:active) {
            float t=(now-flight.start)/duration;
            if (flight.index<0 || t>=1) continue;
            float travel=t*t*(2-t);
            int k=4*count++;
            centers[k]=flight.from.x+(flight.target.x-flight.from.x)*travel;
            centers[k+1]=flight.from.y+(flight.target.y-flight.from.y)*travel;
            centers[k+2]=flight.from.z+(flight.target.z-flight.from.z)*travel;
            centers[k+3]=std::min({1.f,t*10,(1-t)*5});
            sources[k]=flight.nx;
            sources[k+1]=flight.nz;
            sources[k+2]=float(flight.index%columns);
            sources[k+3]=float(flight.index/columns);
        }
    }
};
}
