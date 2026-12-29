package cn.voxwave.local;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;

/** Xenova/wav2vec2-base-960h: 16 kHz, 400 sample receptive field, 320 sample stride. */
final class Align {
    private static final String VOCAB = "____|ETAONIHSRDLUMWCFGYPBVK'XJQZ";
    private static final String[] DIGITS = "ZERO ONE TWO THREE FOUR FIVE SIX SEVEN EIGHT NINE".split(" ");

    static synchronized boolean run(File wav, String text, File model) {
        try {
            String name = wav.getName();
            if (!name.toLowerCase(Locale.ROOT).endsWith(".wav")) return false;
            File base = new File(wav.getParentFile(), name.substring(0, name.length()-4));
            File words = new File(base + ".words"), asr = new File(base + ".asr");
            Files.deleteIfExists(words.toPath());
            Files.deleteIfExists(asr.toPath());
            if (!model.isFile()) return false;
            float[] audio = readWave(wav);
            float[][] logits = infer(audio, model, null);
            String heard = decode(logits);
            save(asr, heard);
            if (heard.isEmpty() || text == null || text.trim().isEmpty()) return false;
            String timings = align(logits, text.trim().split("\\s+"));
            if (timings == null) return false;
            save(words, timings);
            return true;
        } catch (Exception | LinkageError | OutOfMemoryError ex) {
            System.err.println("Align: " + ex);
            return false;
        }
    }

    private static void save(File file, String data) throws IOException {
        Path tmp = Files.createTempFile(file.getAbsoluteFile().getParentFile().toPath(), "align", ".tmp");
        try {
            Files.write(tmp, data.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    private static float[] readWave(File wav) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(wav,"r")) {
            if (r.readInt()!=0x52494646 || r.skipBytes(4)!=4 || r.readInt()!=0x57415645) throw new IOException("Not WAV");
            int format=0, channels=0, rate=0, bits=0, stride=0;
            long pos=0, size=0;
            while (r.getFilePointer()+8 <= r.length()) {
                int id=r.readInt(); long n=Integer.reverseBytes(r.readInt()) & 0xffffffffL;
                long start=r.getFilePointer();
                if (start+n>r.length()) throw new EOFException();
                if (id==0x666d7420 && n>=16) {
                    format=Short.reverseBytes(r.readShort()) & 65535;
                    channels=Short.reverseBytes(r.readShort()); rate=Integer.reverseBytes(r.readInt());
                    r.skipBytes(4); stride=Short.reverseBytes(r.readShort()); bits=Short.reverseBytes(r.readShort());
                    if (format==65534 && n>=40) { r.seek(start+24); format=Short.reverseBytes(r.readShort()); }
                } else if (id==0x64617461) { pos=start; size=n; }
                if (pos!=0 && format!=0) break;
                r.seek(start+n+(n&1));
            }
            if (channels<1 || channels>2 || rate<8000 || rate>96000 || stride!=channels*(bits/8)
                    || !(format==1 && (bits==16 || bits==24 || bits==32) || format==3 && bits==32)
                    || size>32*1024*1024 || size%stride!=0 || size/stride>305*rate) throw new IOException("Unsupported WAV");
            int count=(int)size/stride;
            float[] samples = new float[(int)(count*16000L/rate)];
            if (samples.length<400) throw new IOException("Too short");
            byte[] data=new byte[(int)size]; r.seek(pos); r.readFully(data);
            ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            float prev=0; int j=0;
            for (int i=0;i<count;i++) {
                float s=0;
                for (int c=0;c<channels;c++) {
                    if (format==3) s+=b.getFloat();
                    else if (bits==16) s+=b.getShort()/32768f;
                    else if (bits==24) s+=((b.get()&255)|(b.getShort()<<8))/8388608f;
                    else s+=b.getInt()/2147483648f;
                }
                s/=channels;
                if (!Float.isFinite(s)) throw new IOException("Invalid PCM");
                while (j<samples.length && j*(long)rate<=i*16000L) {
                    samples[j]=s+(prev-s)*((i*16000L-j*(long)rate)/16000f); j++;
                }
                prev=s;
            }
            Arrays.fill(samples,j,samples.length,prev);
            return samples;
        }
    }

    private static float[][] infer(float[] audio, File model, OriginalScore task) throws OrtException, InterruptedException {
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        int frames=1+(audio.length-400)/320;
        float[][] out=new float[frames][];
        try (OrtSession.SessionOptions opt=new OrtSession.SessionOptions()) {
            opt.setIntraOpNumThreads(2);
            opt.setInterOpNumThreads(1);
            opt.setCPUArenaAllocator(false);
            opt.setMemoryPatternOptimization(false);
            try (OrtSession session=env.createSession(model.getAbsolutePath(),opt)) {
                // Keep only the central eight seconds, with one second of context each side.
                for (int t=0;t<frames;t+=400) {
                    if(task!=null)task.progress(8+80*t/frames);
                    int end=Math.min(t+400,frames), left=Math.max(0,t-50), right=Math.min(frames,end+50);
                    float[][] rows=window(session,env,audio,left,right,0);
                    if(task!=null){
                        // Quantized CTC can collapse to blanks or a single run of letters.
                        // Try another convolution phase only on suspect windows.
                        int quality=quality(rows);
                        for(int shift:new int[]{32,96,160}){
                            if(quality>=Math.max(3,(right-left)/18))break;
                            task.progress(8+80*t/frames);
                            float[][] other=window(session,env,audio,left,right,shift);
                            int q=quality(other);if(q>quality){quality=q;rows=other;}
                        }
                    }
                    System.arraycopy(rows,t-left,out,t,end-t);
                }
            }
        }
        return out;
    }

    private static float[][] window(OrtSession session,OrtEnvironment env,float[] audio,int left,int right,int shift)throws OrtException{
        float[] x=Arrays.copyOfRange(audio,left*320+shift,right*320+80+shift);
        double sum=0,sq=0;
        for(float v:x){sum+=v;sq+=v*v;}
        double mean=sum/x.length,inv=1/Math.sqrt(Math.max(0,sq/x.length-mean*mean)+1e-7);
        for(int i=0;i<x.length;i++)x[i]=(float)((x[i]-mean)*inv);
        try(OnnxTensor input=OnnxTensor.createTensor(env,FloatBuffer.wrap(x),new long[]{1,x.length});
            OrtSession.Result result=session.run(Collections.singletonMap("input_values",input))){
            return ((float[][][])result.get(0).getValue())[0];
        }
    }
    private static int quality(float[][] rows){
        int q=0;
        for(String w:decode(rows).split(" ")){
            int n=w.length();if(n==0)continue;
            q+=n>15?-3:n>1&&n<=9?2:1;
        }
        return q;
    }
    // A zero-phase low-pass filter before 24 -> 16 kHz avoids folding treble into
    // the speech band. These temporary files are always 24 kHz mono PCM16.
    private static float[] speechSamples(File wav)throws IOException{
        byte[] bytes=Files.readAllBytes(wav.toPath());
        ShortBuffer x=ByteBuffer.wrap(bytes,44,bytes.length-44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int n=x.remaining(),radius=18;
        float[] out=new float[n*2/3];float[][] taps=new float[2][2*radius+1];
        for(int phase=0;phase<2;phase++){
            double sum=0;
            for(int k=-radius;k<=radius;k++){
                double d=k-phase*.5,angle=Math.PI*d;
                double y=(d==0?2.0/3:Math.sin(angle*2/3)/angle)*(.5+.5*Math.cos(angle/(radius+1)));
                taps[phase][k+radius]=(float)y;sum+=y;
            }
            for(int i=0;i<taps[phase].length;i++)taps[phase][i]/=sum*32768;
        }
        for(int i=0;i<out.length;i++){
            int c=i*3/2;float v=0;float[] coeff=taps[i&1];
            for(int k=Math.max(-radius,-c);k<=Math.min(radius,n-1-c);k++)v+=coeff[k+radius]*x.get(c+k);
            out[i]=v;
        }
        return out;
    }
    // Decode the original CTC emissions and keep their 20 ms locations. No reference
    // transcript or second inference is needed for a captured clip.
    static synchronized String transcribe(File wav,File model,OriginalScore task)throws Exception{
        float[][] rows=infer(speechSamples(wav),model,task);
        StringBuilder sentence=new StringBuilder(),word=new StringBuilder(),times=new StringBuilder();
        int first=0,last=0,prev=0,previousEnd=0;
        for(int t=0;t<=rows.length;t++){
            int id=4;
            if(t<rows.length){float[] row=rows[t];id=0;for(int i=1;i<row.length;i++)if(row[i]>row[id])id=i;}
            if(id==4&&word.length()>0){
                String token=word.toString().toLowerCase(Locale.US);word.setLength(0);
                if(!clean(token).isEmpty()){
                    int a=Math.max(previousEnd,first*20-60),b=Math.min(rows.length*20,(last+1)*20+20);
                    if(sentence.length()>0)sentence.append(' ');
                    if(sentence.length()==0||a-previousEnd>480||token.equals("i")||token.startsWith("i'"))token=Character.toUpperCase(token.charAt(0))+token.substring(1);
                    sentence.append(token);times.append(a).append('\t').append(b).append('\n');previousEnd=b;
                }
            }else if(id>4){
                if(word.length()==0)first=t;
                if(id!=prev)word.append(VOCAB.charAt(id));last=t;
            }
            prev=id;
        }
        if(sentence.length()==0)throw new IOException("没有识别出英文，请换一段人声清晰的视频");
        save(new File(wav.getPath().replaceFirst("\\.wav$",".words")),times.toString());
        return sentence.toString();
    }

    private static String decode(float[][] rows) {
        StringBuilder s=new StringBuilder(); int last=0;
        for (float[] row:rows) {
            int id=0;
            for (int i=1;i<row.length;i++) if (row[i]>row[id]) id=i;
            if (id!=last && id>=4) s.append(id==4?' ':VOCAB.charAt(id));
            last=id;
        }
        return s.toString().trim().replaceAll(" +"," ");
    }

    private static String clean(String word) {
        String upper=Normalizer.normalize(word,Normalizer.Form.NFKD).toUpperCase(Locale.ROOT).replace('’','\'');
        StringBuilder s=new StringBuilder();
        for (int i=0;i<upper.length();i++) {
            char c=upper.charAt(i);
            if (c>='A' && c<='Z' || c=='\'') s.append(c);
            else if (c>='0' && c<='9') s.append(DIGITS[c-'0']);
        }
        return s.toString().replaceAll("^'+|'+$","");
    }

    // CTC Viterbi: even states emit blank; odd states emit transcript labels.
    // Logits suffice because the log-softmax offset is identical for every path.
    private static String align(float[][] rows,String[] words) {
        int frames=rows.length, labels=0;
        int[] ids=new int[frames+1], owner=new int[frames+1];
        for (int w=0;w<words.length;w++) {
            String part=clean(words[w]);
            if (part.isEmpty()) continue;
            if (labels+part.length()+(labels==0?0:1)>frames) return null;
            if (labels>0) { ids[labels]=4; owner[labels++]=-1; }
            for (int j=0;j<part.length();j++) {
                ids[labels]=VOCAB.indexOf(part.charAt(j)); owner[labels++]=w;
            }
        }
        int n=labels*2+1;
        if (labels==0 || (long)n*frames>24000000L) return null;
        float[] prev=new float[n], cur=new float[n];
        Arrays.fill(prev,Float.NEGATIVE_INFINITY); prev[0]=0;
        byte[][] path=new byte[frames][n];
        for (int t=0;t<frames;t++) {
            for (int i=0;i<n;i++) {
                int id=(i&1)==0?0:ids[i/2];
                int from=i;
                if (i>0 && prev[i-1]>prev[from]) from=i-1;
                if (i>=3 && id!=0 && id!=ids[i/2-1] && prev[i-2]>prev[from]) from=i-2;
                cur[i]=prev[from]+rows[t][id]; path[t][i]=(byte)(i-from);
            }
            float[] tmp=prev; prev=cur; cur=tmp;
        }
        int state=prev[n-1]>prev[n-2]?n-1:n-2;
        if (!Float.isFinite(prev[state])) return null;
        int[] start=new int[words.length], end=new int[words.length];
        for (int t=frames-1;t>=0;t--) {
            if ((state&1)!=0) {
                int w=owner[state/2];
                if (w>=0) { start[w]=20*t; if(end[w]==0) end[w]=20*(t+1); }
            }
            state-=path[t][state];
        }
        StringBuilder result=new StringBuilder(); int cursor=0;
        for (int w=0;w<words.length;w++) {
            if (end[w]==0) start[w]=end[w]=cursor; // punctuation retains its index
            result.append(start[w]).append('\t').append(end[w]).append('\n'); cursor=end[w];
        }
        return result.toString();
    }
}
