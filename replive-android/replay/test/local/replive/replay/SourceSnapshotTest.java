package local.replive.replay;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;

public final class SourceSnapshotTest {
    private static int checks;
    private static void check(boolean value,String name) { checks++; if (!value) throw new AssertionError(name); }
    interface Checked { void run() throws IOException; }
    private static void rejects(Checked task,String name) throws IOException {
        boolean rejected=false; try { task.run(); } catch (IOException e) { rejected=true; }
        check(rejected,name);
    }
    private static SourceSnapshot.Message message(long id,String source,long seconds,int type,String content,String path) {
        SourceSnapshot.Message m=new SourceSnapshot.Message();
        m.id=id; m.sourceId=source; m.room="room"; m.sender="voice"; m.name="voice";
        m.seconds=seconds; m.type=type; m.content=content;
        m.imageUrl=""; m.videoUrl=""; m.imagePath=path; m.videoPath=path; m.timeString="";
        return m;
    }
    public static void main(String[] args) throws Exception {
        SourceSnapshot.Room room=new SourceSnapshot.Room("room","voice","voice","https://offline.invalid/2025/01/portrait.jpeg");
        long first=1744901999L;
        SourceSnapshot.Message a=message(3,"one",first,2,"原文\n日本語", "./media/声優/2025/4/2025-04-17-a.JPEG");
        SourceSnapshot.Message duplicate=message(1,"one",first,2,"原文\n日本語", "./media/声優/2025/4/2025-04-17-a.JPEG");
        SourceSnapshot.Message b=message(4,"two",first+1,1,"next", "");
        SourceSnapshot.Message self=message(2,"self",first,1,"own reply", ""); self.name="viewer";
        SourceSnapshot.Snapshot result=SourceSnapshot.prepare(Collections.singletonList(room),Arrays.asList(a,duplicate,b,self));
        check(result.messages.size()==3,"both participants retained and exact duplicates removed");
        check(result.excluded==0 && result.messages.get(1).normalizedSender.isEmpty(),"legacy reply identified from the room context and differing author");
        check(result.messages.get(0).id==1,"dedup keeps minimum source ID");
        check(result.sourceStart.equals("2025-04-17"),"global JST source start");
        check(result.duration==2,"JST date span includes midnight");
        check(result.messages.get(0).day==0 && result.messages.get(0).second==86399,"JST first day time");
        check(result.messages.get(2).day==1 && result.messages.get(2).second==0,"JST midnight time");
        check(result.messages.get(0).content.equals("原文\n日本語"),"original content preserved");
        check(result.messages.get(0).media.equals("media/声優/2025/4/2025-04-17-a.JPEG"),"original directory filename and extension case preserved");
        check(result.rooms.get(0).avatar.equals("media/profile/voice/portrait.jpeg"),"avatar basename and room profile convention");
        check(result.version.matches("[0-9a-f]{64}"),"real content hash");
        SourceSnapshot.Message changed=message(1,"one",first,2,"正文变化", "./media/声優/2025/4/2025-04-17-a.JPEG");
        SourceSnapshot.Snapshot changedResult=SourceSnapshot.prepare(Collections.singletonList(room),Arrays.asList(changed,b));
        check(!result.version.equals(changedResult.version),"content changes snapshot hash");
        SourceSnapshot.Message realAuthor=message(5,"actual",first,1,"actual actor", ""); realAuthor.actualSender="voice";realAuthor.name="renamed";realAuthor.sender="other-context";
        SourceSnapshot.Message spoof=message(6,"spoof",first,1,"viewer copying display name", "");spoof.actualSender="viewer";
        SourceSnapshot.Message renamedLegacy=message(7,"legacy-unknown",0,99,"identity uncertain", "");renamedLegacy.name="";
        SourceSnapshot.Snapshot authorResult=SourceSnapshot.prepare(Collections.singletonList(room),Arrays.asList(realAuthor,spoof,renamedLegacy));
        check(authorResult.messages.size()==2 && authorResult.messages.get(0).normalizedSender.equals("voice"),"actual author ID prioritized over context and display name");
        check(authorResult.messages.get(1).normalizedSender.equals("viewer"),"same display name does not override actual sender");
        check(authorResult.excluded==1,"legacy row without author information excluded");
        rejects(() -> SourceSnapshot.prepare(Collections.singletonList(room),Arrays.asList(duplicate,changed)),"conflicting duplicate rejected");
        SourceSnapshot.Message unknown=message(1,"one",first,1,"", ""); unknown.room="unknown";
        rejects(() -> SourceSnapshot.prepare(Collections.singletonList(room),Collections.singletonList(unknown)),"unknown room rejected");
        rejects(() -> SourceSnapshot.prepare(Collections.singletonList(room),Collections.singletonList(message(1,"one",first,4,"", ""))),"unknown type rejected");
        rejects(() -> SourceSnapshot.prepare(Collections.singletonList(room),Collections.singletonList(message(1,"",first,1,"", ""))),"empty source ID rejected");
        rejects(() -> SourceSnapshot.prepare(Collections.singletonList(room),Collections.singletonList(message(1,"one",first*1000,1,"", ""))),"milliseconds mistaken for source seconds rejected");
        check(SourceSnapshot.normalizeMedia(".\\media\\声優\\2025\\4\\original.jpeg").equals("media/声優/2025/4/original.jpeg"),"Windows relative separators normalized");
        for (String path:Arrays.asList("C:\\media\\voice\\image.jpeg","/media/voice/image.jpeg","\\\\server\\media\\image.jpeg","media/../secret","media//file","")) {
            rejects(() -> SourceSnapshot.normalizeMedia(path),"unsafe media path rejected");
        }
        System.out.println("SourceSnapshotTest: "+checks+" checks passed");
    }
}
