import javax.net.ssl.*;
import javax.swing.*;
import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.math.BigInteger;

public class MioDesktop {
    static final int PORT = 8788;
    static String fingerprint(byte[] der) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256").digest(der);
        return String.format(Locale.ROOT,"%012d",new BigInteger(1,digest).mod(BigInteger.TEN.pow(12)));
    }
    record Identity(SSLContext context,String pin){}
    static Identity identity() throws Exception {
        Path dir=Files.createTempDirectory("MioIdentity-"), file=dir.resolve("session.p12");
        String password=UUID.randomUUID().toString();
        KeyStore store=KeyStore.getInstance("PKCS12");
        try {
            // Use the keytool shipped with this JDK.
            var gen=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool.exe").toString(),
                "-genkeypair","-storetype","PKCS12","-keystore",file.toString(),"-alias","mio",
                "-keyalg","EC","-groupname","secp256r1","-validity","2","-dname","CN=Mio Desktop",
                "-storepass:env","MIO_TEMP_PASS","-noprompt");
            gen.environment().put("MIO_TEMP_PASS",password);
            if(gen.inheritIO().start().waitFor()!=0) throw new IOException("keytool failed");
            try(var in=Files.newInputStream(file)){store.load(in,password.toCharArray());}
        } finally {Files.deleteIfExists(file); Files.deleteIfExists(dir);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(store,password.toCharArray());
        var context=SSLContext.getInstance("TLSv1.3");
        context.init(km.getKeyManagers(),null,null);
        return new Identity(context,fingerprint(store.getCertificate("mio").getEncoded()));
    }
    static int micros(long nanos){
        return Math.clamp(nanos/1000,0,Integer.MAX_VALUE);
    }
    static int normalized(int offset,int size){
        return (int)Math.round(1_000_000.0*offset/Math.max(size-1,1));
    }
    // One reusable buffer per connection. Reserve the unchanged 37-byte header, then append the JPEG
    // directly to the packet so the entire frame can be written to TLS in one call.
    static final class Packet extends ByteArrayOutputStream {
        static final int HEADER=4+1+8+6*4;
        Packet(){super(256*1024);}
        void begin(){count=HEADER;}
        void send(DataOutputStream out,Control c,int captureUs,int resizeUs,int jpegUs,
                  int waitUs,int pointerX,int pointerY) throws IOException {
            ByteBuffer.wrap(buf,0,HEADER).putInt(count-HEADER).put((byte)(c.enabled?1:0)).putLong(c.ping)
                .putInt(captureUs).putInt(resizeUs).putInt(jpegUs).putInt(waitUs)
                .putInt(pointerX).putInt(pointerY);
            writeTo(out);
            out.flush();
        }
    }
    static final class Encoder implements AutoCloseable {
        static final int[] WIDTHS={1024,1280,1440};
        static final float[] QUALITY={.50f,.63f,.76f};
        final javax.imageio.ImageWriter writer=ImageIO.getImageWritersByFormatName("jpeg").next();
        final javax.imageio.ImageWriteParam param=writer.getDefaultWriteParam();
        BufferedImage scaled;
        Encoder(){
            param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
        }
        BufferedImage resize(BufferedImage src,int quality){
            int w=Math.min(WIDTHS[quality],src.getWidth()),h=Math.max(1,src.getHeight()*w/src.getWidth());
            if(w==src.getWidth()&&!src.getColorModel().hasAlpha())return src;
            if(scaled==null||scaled.getWidth()!=w||scaled.getHeight()!=h)
                scaled=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=scaled.createGraphics();
            try{
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(src,0,0,w,h,null);
            }finally{g.dispose();}
            return scaled;
        }
        void jpeg(BufferedImage frame,int quality,float adjustment,Packet packet) throws IOException {
            param.setCompressionQuality(QUALITY[quality]-adjustment);
            try(var target=new javax.imageio.stream.MemoryCacheImageOutputStream(packet)){
                writer.setOutput(target);
                writer.write(null,new javax.imageio.IIOImage(frame,null,null),param);
            }finally{writer.setOutput(null);}
        }
        public void close(){writer.dispose();}
    }
    // One short, fixed message at a time. The local helper validates the active
    // browser immediately before sending a shortcut. Nothing is queued for later.
    static final class BrowserTabs {
        private volatile Process process;
        private volatile boolean closed;
        private volatile boolean initialized;
        private boolean ready;
        private long nextAllowed = System.nanoTime();

        BrowserTabs(){Thread.startVirtualThread(this::run);}
        boolean unavailable(){return closed;}
        boolean starting(){return !initialized && !closed;}
        private static Path compiler() throws IOException {
            Path dotnet=Path.of(System.getenv("SystemRoot"), "Microsoft.NET");
            for(String subdir:new String[]{"Framework64","Framework"}){
                Path csc=dotnet.resolve(subdir).resolve("v4.0.30319").resolve("csc.exe");
                if(Files.isRegularFile(csc))return csc;
            }
            throw new IOException("Windows .NET Framework compiler is unavailable");
        }
        static void compile(Path exe) throws IOException, InterruptedException {
            var csc=new ProcessBuilder(compiler().toString(),"/nologo","/target:exe","/optimize+",
                "/out:"+exe, "BrowserTabs.cs").inheritIO().start();
            if(!csc.waitFor(10,TimeUnit.SECONDS)){
                csc.destroyForcibly().waitFor();
                throw new IOException("Timed out compiling browser helper");
            }
            if(csc.exitValue()!=0)throw new IOException("Could not compile BrowserTabs.cs");
        }
        static void selfTest() throws IOException, InterruptedException {
            Path dir=Files.createTempDirectory("MioTabsCheck-"), exe=dir.resolve("BrowserTabs.exe");
            try{
                compile(exe);
                var check=new ProcessBuilder(exe.toString(),"--self-test").inheritIO().start();
                if(check.waitFor()!=0)throw new IOException("Browser helper self-test failed");
                // Verify startup, pipe invalid-command rejection and EOF shutdown
                // without querying the foreground window or sending any real events.
                var pipe=new ProcessBuilder(exe.toString()).start();
                try {
                    try(var out=pipe.getOutputStream()){out.write("INVALID\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));}
                    if(!pipe.waitFor(3,TimeUnit.SECONDS) || pipe.exitValue()!=0 ||
                        !pipe.inputReader().lines().toList().equals(java.util.List.of("READY","READY")))
                        throw new IOException("Browser helper pipe check failed");
                    System.out.println("PASS browser helper start / invalid message / EOF exit");
                } finally {if(pipe.isAlive())pipe.destroyForcibly().waitFor();}
            }finally{Files.deleteIfExists(exe);Files.deleteIfExists(dir);}
        }
        private void run(){
            Path dir=null,exe=null;
            try {
                if(closed)return;
                dir=Files.createTempDirectory("MioTabs-");
                exe=dir.resolve("BrowserTabs.exe");
                dir.toFile().deleteOnExit();
                exe.toFile().deleteOnExit();
                compile(exe);
                if(closed)return;
                var p=new ProcessBuilder(exe.toString())
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
                process=p;
                if(closed)return;
                try(var responses=p.inputReader()){
                    while(!closed && "READY".equals(responses.readLine())){
                        initialized=true;
                        synchronized(this){ready=true;}
                    }
                }
            } catch(IOException | InterruptedException | RuntimeException ex) {
                System.err.println("Mio browser tabs unavailable: "+ex);
            } finally {
                close();
                try{
                    var p=process;
                    if(p!=null)p.waitFor(1,TimeUnit.SECONDS);
                    if(exe!=null)Files.deleteIfExists(exe);
                    if(dir!=null)Files.deleteIfExists(dir);
                }catch(IOException | InterruptedException ignored){}
            }
        }
        synchronized void request(int op){
            long now=System.nanoTime();
            if(closed || !ready || (op!=14 && op!=15) || now-nextAllowed<0)return;
            ready=false;
            nextAllowed=now+250_000_000L;
            long timestamp=System.currentTimeMillis();
            Thread.startVirtualThread(()->{
                if(closed)return;
                try {
                    var out=process.getOutputStream();
                    out.write((op+" "+timestamp+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    out.flush();
                }catch(IOException ex){close();}
            });
        }
        void close(){
            closed=true;
            var p=process;
            if(p!=null && p.isAlive())p.toHandle().destroy();
        }
    }
    static class Control {
        final Robot mouse;
        volatile BrowserTabs tabs;
        volatile boolean testBrowser=true;
        volatile int lastTabOp;
        volatile boolean enabled, paused;
        volatile int quality=2;
        volatile long ping, lastAck=System.nanoTime();
        volatile boolean held;
        volatile int events;
        final Semaphore slots=new Semaphore(2);
        Control(boolean grant,boolean test) throws Exception {
            mouse=test?null:new Robot();
            enabled=grant;
            if(grant && !test)tabs=new BrowserTabs();
        }
        synchronized void release(){
            if(held && mouse!=null) mouse.mouseRelease(1024);
            held=false;
        }
        private void stopTabs(){
            var active=tabs;
            tabs=null;
            if(active!=null)active.close();
        }
        synchronized void revoke(){enabled=false;release();stopTabs();}
        synchronized void setPaused(boolean value){
            if(value==paused)return;
            paused=value;
            if(paused){release();stopTabs();}
            else if(enabled && mouse!=null)tabs=new BrowserTabs();
        }
        synchronized void tab(int op){
            if((op!=14 && op!=15) || !enabled || paused || held)return;
            if(mouse==null){
                if(testBrowser){lastTabOp=op;events++;}
            }else if(tabs!=null)tabs.request(op);
        }
        synchronized void apply(int op,float x,float y) throws IOException {
            if(op==10){release();return;}
            if(!enabled||paused)return;
            if(!(x>=0&&x<=1&&y>=0&&y<=1)||op<5||op>12)throw new IOException();
            events++;
            if(mouse!=null){
                Rectangle b=GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration().getBounds();
                mouse.mouseMove(b.x+Math.round(x*(b.width-1)),b.y+Math.round(y*(b.height-1)));
            }
            if(op==9&&!held){if(mouse!=null)mouse.mousePress(1024);held=true;}
            if(mouse==null)return;
            if(op==11||op==12)mouse.mouseWheel(op==11?-3:3);
            if(op>=6&&op<=8){
                release();
                int mask=op==8?4096:1024;
                for(int i=0;i<(op==7?2:1);i++){
                    mouse.mousePress(mask);mouse.mouseRelease(mask);
                }
            }
        }
        void receive(DataInputStream in,SSLSocket socket){
            try{
                while(true){
                    int op=in.readUnsignedByte();
                    if(op==1){lastAck=System.nanoTime();if(slots.availablePermits()<2)slots.release();}
                    else if(op==2 || op==3)setPaused(op==2);
                    else if(op==4)quality=Math.min(2,in.readUnsignedByte());
                    else if(op==13)ping=in.readLong();
                    else if(op==14 || op==15)tab(op);
                    else if(op>=5 && op<=12)apply(op,in.readFloat(),in.readFloat());
                    else throw new IOException("unsupported event");
                }
            }catch(IOException ignored){}finally{
                revoke();
                try{socket.close();}catch(IOException ignored){}
            }
        }
    }
    static void stream(SSLSocket socket,DataInputStream input,DataOutputStream out,boolean test,Control c) throws Exception {
        Robot robot=test?null:new Robot();
        socket.setSoTimeout(4500);
        socket.setTcpNoDelay(true);
        out.writeByte(5);
        out.flush();
        c.lastAck=System.nanoTime();
        var reader=Thread.startVirtualThread(()->c.receive(input,socket));
        var guard=Thread.startVirtualThread(()->{
            try{
                while(!socket.isClosed()){
                    Thread.sleep(300);
                    if(System.nanoTime()-c.lastAck>5_000_000_000L){c.revoke();socket.close();}
                }
            }catch(Exception ignored){}
        });
        try(var encoder=new Encoder()){
            var packet=new Packet();
            float adjustment=0;
            long previousWrite=0;
            while(!socket.isClosed()){
                long waitStart=System.nanoTime();
                while(!c.slots.tryAcquire(500,TimeUnit.MILLISECONDS)){
                    if(socket.isClosed())return;
                }
                long start=System.nanoTime(),blocked=start-waitStart;
                // waitUs = current ACK-slot wait + previous packet's TLS write/flush.
                // Deliberate rate limiting and pause sleeps are excluded.
                int waitUs=micros(blocked+previousWrite);
                int pointerX=test?500000:-1,pointerY=pointerX;
                int captureUs=0,resizeUs=0,jpegUs=0;
                packet.begin();
                boolean paused=c.paused;
                if(!paused){
                    int quality=c.quality;
                    BufferedImage frame;
                    if(test){
                        frame=new BufferedImage(1600,900,BufferedImage.TYPE_INT_RGB);
                        var g=frame.createGraphics(); g.setColor(Color.BLUE); g.fillRect(0,0,1600,900); g.dispose();
                    }else{
                        var bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration().getBounds();
                        var pointer=MouseInfo.getPointerInfo();
                        if(pointer!=null){
                            Point p=pointer.getLocation();
                            if(bounds.contains(p)){
                                pointerX=normalized(p.x-bounds.x,bounds.width);
                                pointerY=normalized(p.y-bounds.y,bounds.height);
                            }
                        }
                        long captureStart=System.nanoTime();
                        frame=robot.createScreenCapture(bounds);
                        captureUs=micros(System.nanoTime()-captureStart);
                    }
                    long resizeStart=System.nanoTime();
                    var scaled=encoder.resize(frame,quality);
                    long jpegStart=System.nanoTime();
                    resizeUs=micros(jpegStart-resizeStart);
                    encoder.jpeg(scaled,quality,adjustment,packet);
                    jpegUs=micros(System.nanoTime()-jpegStart);
                }
                long writeStart=System.nanoTime();
                packet.send(out,c,captureUs,resizeUs,jpegUs,waitUs,pointerX,pointerY);
                previousWrite=System.nanoTime()-writeStart;
                if(paused){Thread.sleep(250);continue;}
                adjustment=Math.clamp(adjustment + (blocked+previousWrite>25_000_000L?.02f:-.004f),0f,.12f);
                Thread.sleep(Math.max(0,33-(System.nanoTime()-start)/1_000_000));
            }
        }finally{c.revoke();guard.interrupt();reader.interrupt();}
    }

    // No client input is valid before the approval byte. Detect a cancelled
    // request immediately so an old confirmation cannot block the next pairing.
    static boolean awaitDecision(SSLSocket socket, DataInputStream input,
                                 CompletableFuture<Boolean> decision) throws IOException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        socket.setSoTimeout(120);
        while(!decision.isDone() && System.nanoTime()<deadline){
            try {
                input.read();
                return false; // peer closed or sent data before approval
            } catch(SocketTimeoutException waiting) {
                // A timeout lets us check the local consent button.
            }
        }
        return decision.getNow(false);
    }

    volatile Control control;
    final JCheckBox grant=new JCheckBox("允许本次操控鼠标及切换浏览器标签（默认关闭）");
    final JButton revoke=new JButton("收回控制");
    final JFrame frame=new JFrame("Mio V0.5  |  共享主屏");
    final JLabel status=new JLabel("等待连接");
    final JButton allow=new JButton("允许共享主屏"), stop=new JButton("拒绝 / 停止共享");
    volatile SSLSocket current;
    CompletableFuture<Boolean> approval;
    void controlsHotKey(JPanel panel){
        var label=new JLabel("急停：助手窗口内按 Esc");
        panel.add(label);
        Thread.startVirtualThread(()->{
            try{
                var proc=new ProcessBuilder("powershell.exe","-NoProfile","-NonInteractive","-File","StopKey.ps1")
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
                Runtime.getRuntime().addShutdownHook(new Thread(proc::destroy));
                try(var lines=proc.inputReader()){
                    String msg;
                    while((msg=lines.readLine())!=null){
                        if(msg.equals("READY")) SwingUtilities.invokeLater(()->label.setText("全局急停：Ctrl + Alt + F11"));
                        if(msg.equals("STOP")) SwingUtilities.invokeLater(()->stop.doClick());
                    }
                }
            } catch(IOException ignored){} finally{
                SwingUtilities.invokeLater(()->label.setText("全局急停未启用 · 切回助手按 Esc 或停止共享"));
            }
        });
        panel.registerKeyboardAction(e->stop.doClick(), KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
    }
    void show(Identity id, InetAddress address, SSLServerSocket server){
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        var panel=new JPanel(new GridLayout(0,1,6,8));
        panel.setBorder(BorderFactory.createEmptyBorder(15,20,15,20));
        panel.add(new JLabel("电脑 IP     "+address.getHostAddress()+"     ·     TLS / 8788"));
        panel.add(new JLabel("桌面连接码     "+id.pin().replaceAll("(.{4})(?!$)","$1   ")));
        panel.add(new JLabel("仅当头显核对码一致时允许。整个主屏及通知都将可见。"));
        panel.add(status);
        grant.setEnabled(false);panel.add(grant);
        String browserHint="仅支持在前台的 Chrome、Edge 或 Firefox 切换标签";
        var tabStatus=new JLabel(browserHint);
        panel.add(tabStatus);
        new javax.swing.Timer(400,e->{
            var live=control;
            var tabs=live==null?null:live.tabs;
            tabStatus.setText(tabs!=null && tabs.unavailable()?"切换标签未启用 · 请查看助手控制台":
                tabs!=null && tabs.starting()?"正在准备浏览器切换…":browserHint);
        }).start();
        revoke.setEnabled(false);
        revoke.addActionListener(e->{
            var c=control;if(c!=null)c.revoke();
            grant.setSelected(false);revoke.setEnabled(false);status.setText("仅观看 · 已收回控制");
        });
        controlsHotKey(panel);
        frame.addWindowListener(new java.awt.event.WindowAdapter(){
            public void windowClosing(java.awt.event.WindowEvent event){var live=control;if(live!=null)live.revoke();}
        });
        var controls=new JPanel();
        controls.add(allow);controls.add(stop);controls.add(revoke);panel.add(controls);
        allow.setEnabled(false);stop.setEnabled(false);
        allow.addActionListener(e->{if(approval!=null) approval.complete(true);grant.setEnabled(false);allow.setEnabled(false);});
        stop.addActionListener(e->{
            var live=control;if(live!=null)live.revoke();if(approval!=null) approval.complete(false);
            var client=current;
            if(client!=null) Thread.startVirtualThread(()->{try{client.close();}catch(IOException ignored){}});
            allow.setEnabled(false); stop.setEnabled(false); status.setText("已停止共享");
        });
        frame.setContentPane(panel); frame.pack();frame.setLocationRelativeTo(null);frame.setVisible(true);
        Thread.startVirtualThread(()->{
            while(!server.isClosed()){
                try(var socket=(SSLSocket)server.accept()){
                    if(!socket.getInetAddress().isSiteLocalAddress())continue;
                    current=socket;
                    socket.setSoTimeout(6000);
                    socket.startHandshake();
                    var input=new DataInputStream(socket.getInputStream());
                    var out=new DataOutputStream(socket.getOutputStream());
                    int number=input.readInt();
                    if(number<100000 || number>999999)continue;
                    var decision=new CompletableFuture<Boolean>();
                    SwingUtilities.invokeAndWait(()->{
                        grant.setSelected(false);grant.setEnabled(true);approval=decision;allow.setEnabled(true);stop.setEnabled(true);
                        status.setText("核对码  "+number+"    来自  "+socket.getInetAddress().getHostAddress());
                        frame.setState(Frame.NORMAL);frame.toFront();
                    });
                    if(!awaitDecision(socket,input,decision)) continue;
                    var c=new Control(grant.isSelected(),false);
                    control=c;
                    SwingUtilities.invokeAndWait(()->{
                        revoke.setEnabled(c.enabled);
                        status.setText((c.enabled?"可控制 · ":"只读 · ")+"正在共享主屏    "+socket.getInetAddress().getHostAddress());
                        frame.setTitle("● Mio 主屏共享中 · 点此停止");
                        frame.setState(Frame.ICONIFIED);
                    });
                    stream(socket,input,out,false,c);
                }catch(Exception ex){
                    System.err.println("Mio: "+ex.getClass().getSimpleName());
                }finally{
                    var live=control;if(live!=null)live.revoke();control=null;current=null;
                    SwingUtilities.invokeLater(()->{
                        grant.setSelected(false);grant.setEnabled(false);revoke.setEnabled(false);approval=null;allow.setEnabled(false);stop.setEnabled(false);
                        frame.setTitle("Mio V0.5  |  共享主屏");
                        status.setText("未共享 · 等待连接");
                        frame.setState(Frame.NORMAL);
                    });
                }
            }
        });
    }

    public static void main(String[] args) throws Exception {
        if(args.length>0){
            if(args.length==1 && args[0].equals("--check-tabs")){BrowserTabs.selfTest();return;}
            throw new IllegalArgumentException("Only --check-tabs is supported");
        }
        ImageIO.setUseCache(false);
        var id=identity();
        var choices=NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(a->a instanceof Inet4Address && a.isSiteLocalAddress()).map(InetAddress::getHostAddress).toArray(String[]::new);
        if(choices.length==0){JOptionPane.showMessageDialog(null,"请先连接局域网");return;}
        String choice=choices.length==1?choices[0]:(String)JOptionPane.showInputDialog(null,"选择与头显同一 Wi-Fi 的地址","Mio",JOptionPane.PLAIN_MESSAGE,null,choices,choices[0]);
        if(choice==null)return;
        var ip=InetAddress.getByName(choice);
        var server=(SSLServerSocket)id.context().getServerSocketFactory().createServerSocket(PORT,1,ip);
        server.setEnabledProtocols(new String[]{"TLSv1.3"});
        SwingUtilities.invokeLater(()->new MioDesktop().show(id,ip,server));
    }
}
