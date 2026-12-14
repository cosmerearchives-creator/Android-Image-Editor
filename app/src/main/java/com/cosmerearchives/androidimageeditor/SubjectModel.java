package com.cosmerearchives.androidimageeditor;

import ai.onnxruntime.*;
import java.nio.FloatBuffer;
import java.util.Collections;

/** Reuse sessions across a batch, release native memory when the operation finishes. */
final class SubjectModel implements AutoCloseable {
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final boolean portrait;
    private final String input, output;

    SubjectModel(java.nio.ByteBuffer model,boolean portrait) throws OrtException {
        this.portrait=portrait;
        try (OrtSession.SessionOptions options=new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(Math.min(3,Runtime.getRuntime().availableProcessors()));
            options.setInterOpNumThreads(1);
            session=env.createSession(model,options);
        }
        input=session.getInputNames().iterator().next();
        output=portrait ? "output" : "1959";
    }

    float[] predict(int[] pixels,int width,int height) throws OrtException {
        float[] mask=infer(pixels,width,height);
        if (portrait) return mask;
        // The general model has a fixed input size. Average both orientations to
        // reduce asymmetric edge errors without changing the source pixels.
        int[] reflected=new int[pixels.length];
        for (int y=0;y<height;y++) for (int x=0;x<width;x++)
            reflected[y*width+x]=pixels[y*width+width-1-x];
        float[] second=infer(reflected,width,height);
        for (int y=0;y<height;y++) for (int x=0;x<width;x++) {
            int i=y*width+x;
            mask[i]=(mask[i]+second[y*width+width-1-x])*.5f;
        }
        return mask;
    }

    private float[] infer(int[] pixels,int width,int height) throws OrtException {
        int n=width*height;
        FloatBuffer rgb=FloatBuffer.allocate(3*n);
        float[] mean=portrait ? new float[]{.5f,.5f,.5f} : new float[]{.485f,.456f,.406f};
        float[] std=portrait ? new float[]{.5f,.5f,.5f} : new float[]{.229f,.224f,.225f};
        for(int c=0;c<3;c++){
            int shift=16-8*c;
            for(int p:pixels) rgb.put((((p>>shift)&255)/255f-mean[c])/std[c]);
        }
        rgb.rewind();
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,rgb,new long[]{1,3,height,width});
            OrtSession.Result result=session.run(Collections.singletonMap(input,tensor),
                    Collections.singleton(output))){
            float[] mask=new float[n];
            ((OnnxTensor)result.get(0)).getFloatBuffer().get(mask);
            return mask;
        }
    }

    @Override public void close() throws OrtException { session.close(); }
}
