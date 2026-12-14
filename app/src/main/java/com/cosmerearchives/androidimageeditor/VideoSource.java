package com.cosmerearchives.androidimageeditor;

import android.media.MediaDataSource;
import java.io.IOException;

final class VideoSource extends MediaDataSource {
    private final MediaRecord record;
    VideoSource(MediaRecord record) { this.record = record; }
    @Override public long getSize() { return record.size(); }
    @Override public int readAt(long pos,byte[] data,int offset,int size) throws IOException {
        return record.read(pos,data,offset,size);
    }
    @Override public void close() throws IOException { record.close(); }
}
