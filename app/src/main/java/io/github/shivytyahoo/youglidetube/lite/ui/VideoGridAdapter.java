package io.github.shivytyahoo.youglidetube.lite.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.core.CommunityApi;

/** Video cards for the home/search/history grid. Views are recycled. */
public final class VideoGridAdapter extends BaseAdapter {
    private final java.util.Set<String> brandingRequested =
            new java.util.HashSet<String>();

    private final Context context;
    private final boolean tv;
    private final List<VideoItem> items = new ArrayList<VideoItem>();

    /** Tapping the channel name/avatar opens that channel. */
    public interface ChannelListener {
        void onChannel(VideoItem item);
    }

    private ChannelListener channelListener;
    private boolean channelFocusable;
    private final List<Long> stableIds = new ArrayList<Long>();

    /**
     * Let D-pad focus land on the channel avatar/name (TV channel
     * opening from a card). Off by default: it adds a focus stop
     * per card, so screens opt in.
     */
    public void setChannelFocusable(boolean focusable) {
        channelFocusable = focusable;
        notifyDataSetChanged();
    }

    public void setChannelListener(ChannelListener listener) {
        channelListener = listener;
    }

    public VideoGridAdapter(Context context, boolean tv) {
        this.context = context;
        this.tv = tv;
    }

    public void setItems(List<VideoItem> videos) {
        items.clear();
        stableIds.clear();
        appendAll(videos);
        notifyDataSetChanged();
    }

    /** Prepend deduped items (guest recommender shelves on Home). */
    public void prependItems(List<VideoItem> videos) {
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (VideoItem item : items) {
            seen.add(item.id);
        }
        List<VideoItem> fresh = new ArrayList<VideoItem>();
        for (VideoItem item : videos) {
            if (item != null && seen.add(item.id)) {
                fresh.add(item);
            }
        }
        items.addAll(0, fresh);
        notifyDataSetChanged();
    }

    public void addItems(List<VideoItem> videos) {
        appendAll(videos);
        notifyDataSetChanged();
    }

    private void appendAll(List<VideoItem> videos) {
        if (videos == null) {
            return;
        }
        for (VideoItem video : videos) {
            if (video == null) {
                continue;
            }
            // Unique stable id per row: duplicate videos in one
            // feed get occurrence-mixed ids, never a shared one.
            int occurrence = 0;
            for (VideoItem existing : items) {
                if (video.id != null && video.id.equals(existing.id)) {
                    occurrence++;
                }
            }
            items.add(video);
            stableIds.add(stableId(video.id, occurrence));
        }
    }

    private static long stableId(String id, int occurrence) {
        long hash = 0xcbf29ce484222325L; // FNV-1a 64
        String value = id == null ? "" : id;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash ^ (occurrence * 0x9e3779b97f4a7c15L);
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public VideoItem getItem(int position) {
        return position >= 0 && position < items.size()
                ? items.get(position) : null;
    }

    @Override
    public long getItemId(int position) {
        return position >= 0 && position < stableIds.size()
                ? stableIds.get(position) : position;
    }

    @Override
    public boolean hasStableIds() {
        return true;
    }

    private static final class Holder {
        ImageView thumb;
        TextureView preview;
        String boundId = "";
        TextView duration;
        TextView title;
        TextView meta;
        ImageView avatar;
        TextView channel;
        ProgressView progress;
        TextView aiBadge;
    }

    /** Continue-watching bar: accent fill over a dark track. */
    private static final class ProgressView extends View {
        private final android.graphics.Paint paint =
                new android.graphics.Paint();
        private float fraction;

        ProgressView(Context context) {
            super(context);
            setFocusable(false);
        }

        void setFraction(float value) {
            fraction = Math.max(0f, Math.min(1f, value));
            setVisibility(fraction > 0f && fraction < 1f
                    ? View.VISIBLE : View.GONE);
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            paint.setColor(0x66000000);
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            paint.setColor(Ui.ACCENT);
            canvas.drawRect(0, 0, getWidth() * fraction, getHeight(), paint);
        }
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null
                || !(convertView.getTag() instanceof Holder)) {
            convertView = buildCard();
            holder = (Holder) convertView.getTag();
        } else {
            holder = (Holder) convertView.getTag();
        }
        if (position < 0 || position >= items.size()) {
            return convertView;
        }
        VideoItem item = items.get(position);
        // A recycled card must never keep another video's preview
        // surface visible; FeedPreview re-shows it when it starts.
        if (!item.id.equals(holder.boundId)) {
            holder.boundId = item.id;
            holder.preview.setVisibility(View.GONE);
        }
        int thumbWidth = parent.getWidth() > 0
                ? Math.max(Ui.dp(context, 240), parent.getWidth() / (tv ? 4 : 1))
                : Ui.dp(context, 360);
        CommunityApi.Branding branding = null;
        if (CommunityApi.enabled(context, CommunityApi.KEY_DEARROW)) {
            branding = CommunityApi.cachedBranding(item.id);
            if (branding == null && brandingRequested.size() < 1000
                    && brandingRequested.add(item.id)) {
                CommunityApi.fetchBranding(item.id, durationSeconds(item),
                        new CommunityApi.Callback<CommunityApi.Branding>() {
                            @Override
                            public void onResult(CommunityApi.Branding result) {
                                if (result != null && !result.isEmpty()) {
                                    notifyDataSetChanged();
                                }
                            }
                        });
            }
        }
        // DeArrow replaces only with real values; an empty
        // title/thumbnail must never blank the card.
        String thumbUrl = branding != null && branding.thumbnailUrl != null
                && !branding.thumbnailUrl.isEmpty()
                ? branding.thumbnailUrl : item.thumbUrl();
        ThumbLoader.get(context).load(holder.thumb, thumbUrl, thumbWidth);
        holder.duration.setText(safe(item.duration));
        holder.duration.setVisibility(safe(item.duration).isEmpty()
                ? View.GONE : View.VISIBLE);
        holder.title.setText(branding != null && branding.title != null
                && !branding.title.isEmpty()
                ? branding.title : safe(item.title));
        holder.progress.setFraction(item.durationMs > 0
                ? (float) item.positionMs / (float) item.durationMs : 0f);
        boolean ai = item.hasAiLabel();
        holder.aiBadge.setVisibility(ai ? View.VISIBLE : View.GONE);
        if (ai) {
            holder.aiBadge.setText(item.aiLabel);
        }
        bindChannel(holder, item);
        holder.meta.setText(safe(item.meta).isEmpty()
                ? "" : " - " + item.meta);
        return convertView;
    }

    private void bindChannel(Holder holder, final VideoItem item) {
        holder.channel.setText(safe(item.channel));
        holder.channel.setVisibility(safe(item.channel).isEmpty()
                ? View.GONE : View.VISIBLE);
        if (item.channelAvatarUrl != null && !item.channelAvatarUrl.isEmpty()) {
            holder.avatar.setVisibility(View.VISIBLE);
            ThumbLoader.get(context).load(holder.avatar, item.channelAvatarUrl,
                    Ui.dp(context, 72));
        } else {
            holder.avatar.setVisibility(View.GONE);
            holder.avatar.setTag(null);
            holder.avatar.setImageBitmap(null);
        }
        View.OnClickListener open = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (channelListener != null && item.channelId != null
                        && !item.channelId.isEmpty()) {
                    channelListener.onChannel(item);
                }
            }
        };
        holder.channel.setOnClickListener(open);
        holder.avatar.setOnClickListener(open);
        boolean focusable = channelFocusable && item.channelId != null
                && !item.channelId.isEmpty();
        holder.channel.setFocusable(focusable);
        holder.avatar.setFocusable(focusable);
        holder.channel.setBackground(focusable
                ? Ui.focusableBackground(context, Ui.BG, Ui.RADIUS_S)
                : null);
        holder.avatar.setBackground(focusable
                ? Ui.focusableBackground(context, Ui.SURFACE_LIGHT, 16)
                : Ui.rounded(context, Ui.SURFACE_LIGHT, 16));
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private View buildCard() {
        // Outer padding leaves room for the focus ring so it never clips text.
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(context, 6);
        card.setPadding(pad, pad, pad, pad);
        card.setLayoutParams(new AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout thumbFrame = new FrameLayout(context);
        thumbFrame.setBackground(Ui.cardBackground(context));
        ImageView thumb = new ImageView(context);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Ui.clipRounded(thumb, Ui.RADIUS_CARD);
        thumbFrame.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Feed-preview surface over the thumbnail, hidden until
        // FeedPreview actually starts on this card.
        TextureView preview = new TextureView(context);
        preview.setVisibility(View.GONE);
        preview.setFocusable(false);
        preview.setClickable(false);
        Ui.clipRounded(preview, Ui.RADIUS_CARD);
        thumbFrame.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView duration = Ui.text(context, "", 12, Ui.TEXT, true);
        duration.setBackground(Ui.rounded(context, 0xD9000000, Ui.RADIUS_S));
        int dPad = Ui.dp(context, 4);
        duration.setPadding(dPad * 2, dPad / 2, dPad * 2, dPad / 2);
        FrameLayout.LayoutParams durationParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        durationParams.gravity = Gravity.BOTTOM | Gravity.END;
        durationParams.setMargins(0, 0, Ui.dp(context, 6), Ui.dp(context, 6));
        thumbFrame.addView(duration, durationParams);
        ProgressView progress = new ProgressView(context);
        progress.setVisibility(View.GONE);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 3));
        progressParams.gravity = Gravity.BOTTOM;
        thumbFrame.addView(progress, progressParams);
        TextView aiBadge = Ui.text(context, "", 11, Ui.TEXT, true);
        aiBadge.setBackground(Ui.rounded(context, 0xD9000000, Ui.RADIUS_S));
        aiBadge.setPadding(Ui.dp(context, Ui.SPACE_S), Ui.dp(context, 2),
                Ui.dp(context, Ui.SPACE_S), Ui.dp(context, 2));
        aiBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams aiParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        aiParams.gravity = Gravity.TOP | Gravity.START;
        aiParams.setMargins(Ui.dp(context, 6), Ui.dp(context, 6), 0, 0);
        thumbFrame.addView(aiBadge, aiParams);
        // 16:9 thumbnail whatever the column width is.
        LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0);
        thumbFrame.setLayoutParams(thumbParams);
        thumbFrame.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int width = right - left;
                int wanted = width * 9 / 16;
                if (width > 0 && v.getHeight() != wanted) {
                    ViewGroup.LayoutParams params = v.getLayoutParams();
                    params.height = wanted;
                    v.setLayoutParams(params);
                }
            }
        });
        card.addView(thumbFrame);

        TextView title = Ui.text(context, "", tv ? 16 : 15, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setMinLines(2);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(0, Ui.dp(context, 8), 0, 0);
        card.addView(title, titleParams);

        // Channel row: avatar + tappable channel name, then views/date.
        LinearLayout channelRow = new LinearLayout(context);
        channelRow.setOrientation(LinearLayout.HORIZONTAL);
        channelRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(context, 4), 0, 0);
        card.addView(channelRow, rowParams);
        ImageView avatar = new ImageView(context);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setBackground(Ui.rounded(context, Ui.SURFACE_LIGHT, 16));
        Ui.clipCircle(avatar);
        avatar.setClickable(true);
        avatar.setFocusable(false);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(
                Ui.dp(context, 32), Ui.dp(context, 32));
        avatarParams.setMargins(0, 0, Ui.dp(context, 8), 0);
        channelRow.addView(avatar, avatarParams);
        TextView channel = Ui.text(context, "", 13, Ui.TEXT, true);
        channel.setMaxLines(1);
        channel.setEllipsize(TextUtils.TruncateAt.END);
        channel.setClickable(true);
        channel.setFocusable(false);
        channel.setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 6));
        channelRow.addView(channel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView meta = Ui.text(context, "", 13, Ui.TEXT_SECONDARY, false);
        meta.setMaxLines(1);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        channelRow.addView(meta, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Holder holder = new Holder();
        holder.thumb = thumb;
        holder.preview = preview;
        holder.duration = duration;
        holder.title = title;
        holder.meta = meta;
        holder.avatar = avatar;
        holder.channel = channel;
        holder.progress = progress;
        holder.aiBadge = aiBadge;
        card.setTag(holder);
        return card;
    }

    /**
     * Preview surface of the visible card at {@code position}, or
     * null when that card is off-screen/recycled to another video.
     */
    public TextureView previewSurface(AbsListView parent, int position) {
        if (parent == null || position < 0) {
            return null;
        }
        int childIndex = position - parent.getFirstVisiblePosition();
        if (childIndex < 0 || childIndex >= parent.getChildCount()) {
            return null;
        }
        View child = parent.getChildAt(childIndex);
        if (child == null || !(child.getTag() instanceof Holder)) {
            return null;
        }
        Holder holder = (Holder) child.getTag();
        VideoItem item = getItem(position);
        return item != null && item.id.equals(holder.boundId)
                ? holder.preview : null;
    }

    private static int durationSeconds(VideoItem item) {
        int seconds = 0;
        try {
            for (String part : safe(item.duration).split(":")) {
                seconds = seconds * 60 + Integer.parseInt(part.trim());
            }
        } catch (Exception e) {
            return 0;
        }
        return seconds;
    }
}
