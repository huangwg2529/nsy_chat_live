import { format } from "date-fns";
import type { ReplyVideo } from "../../types/chat";

interface ReplyVideoListProps {
  videos: ReplyVideo[];
  isLoading: boolean;
}

const ReplyVideoList = ({ videos, isLoading }: ReplyVideoListProps) => {
  if (isLoading) {
    return <div className="flex flex-1 items-center justify-center text-sm text-muted-foreground">正在加载 reply video…</div>;
  }
  if (videos.length === 0) {
    return <div className="flex flex-1 items-center justify-center text-sm text-muted-foreground">该人员暂无 reply video</div>;
  }
  return (
    <main className="flex-1 overflow-y-auto p-4">
      <div className="mx-auto grid max-w-5xl gap-4">
        {videos.map((video) => (
          <article key={video.videoId} className="overflow-hidden rounded-lg border bg-background shadow-sm md:flex">
            <video className="aspect-video w-full bg-black object-contain md:w-1/2" controls preload="metadata" src={video.videoLocalUrl} />
            <div className="flex-1 space-y-2 p-4 text-sm">
              <div className="text-muted-foreground">
                {video.createTime > 0 ? format(new Date(video.createTime * 1000), "yyyy-MM-dd HH:mm") : ""}
              </div>
              {video.questionerName && <div><span className="font-medium">投稿人：</span>{video.questionerName}</div>}
              {video.question && <p className="whitespace-pre-wrap break-words text-foreground">{video.question}</p>}
            </div>
          </article>
        ))}
      </div>
    </main>
  );
};

export default ReplyVideoList;
