#include "../app/src/main/cpp/gallery_flights.h"
#include <cassert>
#include <cmath>

int main() {
    using Flights=vrui::GalleryFlights;
    Flights flights;
    auto advance=[&](float time,int interval,Flights::Point head,Flights::Point forward) {
        flights.update(time,interval,10,5,2,3.f,head,forward);
    };
    Flights::Point viewer{0,.5f,0},front{0,0,-1};
    advance(.1f,0,viewer,front);
    assert(flights.count==0);
    advance(.5f,1,viewer,front);
    assert(flights.count==0);
    advance(1,1,viewer,front);
    assert(flights.count==1 && flights.active[0].index==2);
    assert(flights.sources[2]==2 && flights.sources[3]==0);
    assert(std::abs(flights.centers[0])<1e-5f);
    assert(std::abs(flights.centers[1]-1.35f)<1e-5f);
    assert(std::abs(flights.centers[2]+3)<1e-5f);
    auto turn=Flights::rotate(front,1.5707963f);
    advance(2,1,{.5f,0,1},turn);
    assert(flights.active[0].index!=2);
    advance(3,1,{1,0,1},turn);
    // Halfway through time the eased trajectory has moved 37.5% toward
    // the original target, independently of the new position and direction.
    assert(flights.count==3);
    assert(std::abs(flights.centers[8])<1e-5f);
    assert(std::abs(flights.centers[9]-(1.35f*.625f+.5f*.375f))<1e-5f);
    assert(std::abs(flights.centers[10]+1.875f)<1e-5f);
    advance(4,1,viewer,front);
    assert(flights.count==4);
    advance(5,1,viewer,front);
    assert(flights.count==4 && flights.active[3].start==2);
    flights={};
    advance(2,3,viewer,front);
    advance(5,3,viewer,front);
    assert(flights.count==2);
    advance(6,3,viewer,front);
    assert(flights.count==1);
}
