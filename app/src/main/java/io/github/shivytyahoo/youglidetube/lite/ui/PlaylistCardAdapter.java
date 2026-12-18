package io.github.shivytyahoo.youglidetube.lite.ui;

import android.content.Context;
import android.view.Gravity;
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

import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;

/**
 * Playlist cards: rounded thumbnail with a stacked-cards edge and a
 * count badge, title, channel/count line. Used by the channel
 * Playlists tab and search playlist results — never plain text rows.
 */
public final class PlaylistCardAdapter extends BaseAdapter {

    public static final class Card {
        public String id = "";
        public String title = "";
        public String channel = "";
        public String countText = "";
        public String thumbUrl = "";
    }

    private final Context context;
    private final boolean tv;
    private final List<Card> items = new ArrayList<Card>();

    public PlaylistCardAdapter(Context context, boolean tv) {
        this.context = context;
        this.tv = tv;
    }

    public void setItems(List<Card> cards) {
        items.clear();
        if (cards != null) {
            items.addAll(cards);
        }
        notifyDataSetChanged();
    }

    public void addItems(List<Card> cards) {
        if (cards != null) {
            items.addAll(cards);
            notifyDataSetChanged();
        }
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Card getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    private static final class Holder {
        ImageView thumb;
        TextView badge;
        TextView title;
        TextView sub;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null) {
            convertView = buildCard();
            holder = (Holder) convertView.getTag();
        } else {
            holder = (Holder) convertView.getTag();
        }
        Card card = items.get(position);
        holder.title.setText(card.title);
        StringBuilder sub = new StringBuilder();
        if (!card.channel.isEmpty()) {
            sub.append(card.channel);
        }
        if (!card.countText.isEmpty()) {
            if (sub.length() > 0) {
                sub.append("  -  ");
            }
            sub.append(card.countText);
        }
        holder.sub.setText(sub.toString());
        holder.sub.setVisibility(sub.length() == 0 ? View.GONE : View.VISIBLE);
        holder.badge.setText(card.countText.isEmpty()
                ? "Playlist" : card.countText);
        if (card.thumbUrl != null && !card.thumbUrl.isEmpty()) {
            ThumbLoader.get(context).load(holder.thumb, card.thumbUrl,
                    Ui.dp(context, 480));
        } else {
            holder.thumb.setTag(null);
            holder.thumb.setImageBitmap(null);
        }
        return convertView;
    }

    private View buildCard() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(context, 6), Ui.dp(context, 6),
                Ui.dp(context, 6), Ui.dp(context, 10));
        card.setLayoutParams(new AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout thumbFrame = new FrameLayout(context);
        thumbFrame.setBackground(Ui.rounded(context, Ui.SURFACE_LIGHT, 14));
        Ui.clipRounded(thumbFrame, 14);
        ImageView thumb = new ImageView(context);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbFrame.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        // Stacked-cards edge at the bottom + count badge, official style.
        View stackEdge = new View(context);
        stackEdge.setBackgroundColor(0x66FFFFFF);
        FrameLayout.LayoutParams edgeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 3));
        edgeParams.gravity = Gravity.BOTTOM;
        edgeParams.setMargins(Ui.dp(context, 10), 0, Ui.dp(context, 10),
                Ui.dp(context, 5));
        thumbFrame.addView(stackEdge, edgeParams);
        TextView badge = Ui.text(context, "", 11, Ui.TEXT, true);
        badge.setBackground(Ui.rounded(context, 0xCC000000, 6));
        badge.setPadding(Ui.dp(context, 7), Ui.dp(context, 3),
                Ui.dp(context, 7), Ui.dp(context, 3));
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.gravity = Gravity.BOTTOM | Gravity.END;
        badgeParams.setMargins(0, 0, Ui.dp(context, 8), Ui.dp(context, 10));
        thumbFrame.addView(badge, badgeParams);
        card.addView(thumbFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, tv ? 150 : 110)));

        Holder holder = new Holder();
        holder.thumb = thumb;
        holder.badge = badge;
        holder.title = Ui.text(context, "", tv ? 16 : 15, Ui.TEXT, true);
        holder.title.setMaxLines(2);
        holder.title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(Ui.dp(context, 2), Ui.dp(context, 8),
                Ui.dp(context, 2), 0);
        card.addView(holder.title, titleParams);
        holder.sub = Ui.text(context, "", 13, Ui.TEXT_SECONDARY, false);
        holder.sub.setMaxLines(1);
        holder.sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        subParams.setMargins(Ui.dp(context, 2), Ui.dp(context, 2),
                Ui.dp(context, 2), 0);
        card.addView(holder.sub, subParams);
        card.setTag(holder);
        return card;
    }
}
