package local.replive.replay;

/** 原反向列表的首项位置与跨项累计偏移。 */
final class ReplayLatestPosition {
    private int index=-1,offset,accumulated;
    void reset(){index=-1;offset=0;accumulated=0;}
    void update(int nextIndex,int nextOffset) {
        if(index<0 || nextIndex==0)accumulated=nextOffset;
        else if(index==nextIndex)accumulated+=nextOffset-offset;
        else if(index>nextIndex)accumulated-=offset;
        else accumulated+=nextOffset;
        index=nextIndex;offset=nextOffset;
    }
    boolean visible(float density){return index>=2 || accumulated/density>86f;}
    int accumulated(){return accumulated;}
}
