/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

import info.brusdeylins.tabletfx.TabletConfig.Scope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.Region;
import javafx.util.Duration;

/**
 * Keeps the layout of a {@link SplitPane} per display setup ({@link Scope#DISPLAY}: display + window + tab) — the
 * split that suits the 49" ultrawide is wrong on the laptop panel. Without a {@linkplain Builder#side side} it keeps
 * the divider positions as fractions; with one, the pixel size of that side, clamped to its bounds, while the other
 * item keeps its own minimum: where there is no room, the side narrows first, down to its minimum.
 *
 * <p>
 * Without {@link Builder#stackBelowAspect(double)} the orientation stays as the split has it. With it, the split
 * stacks its items once its own width/height drops below the threshold or the items no longer fit side by side, and
 * unstacks again — live, with a hysteresis of ±5 %. Positions and sizes are filed per orientation; the tablet type's
 * last drag ({@link Scope#CLASS}) is the start value of a tab without its own. Only a user drag is filed, after a
 * quiet period and as one write — never a position the layout chose itself (a restore, an orientation switch, the
 * skin's clamp, a narrowing). FX thread only.
 *
 * <pre>{@code
 * layout = SplitLayout.forDisplay(this, "help.sidebar", split)
 *         .side(tree, SplitLayout.Side.START, 200, 450, 300)
 *         .stackBelowAspect(1.2)
 *         .install();
 * // in onDisplayChange():
 * layout.apply();
 * }</pre>
 *
 * @author Matthias Brusdeylins
 * @since 0.1.0
 */
public final class SplitLayout
{

    /** Where the side sits: left or top ({@link #START}), right or bottom ({@link #END}). */
    public enum Side {
        START, END
    }

    /** Quiet period that collapses a drag gesture into one write. */
    private static final Duration QUIET = Duration.millis(400);

    /** Relative distance from the threshold an orientation keeps — no flicker at the threshold. */
    private static final double HYSTERESIS = 0.05;

    /** The owning tablet's configuration — DISPLAY and CLASS scope. */
    private final TabletConfig tablet;

    /** Property key prefix, {@code .h.}/{@code .v.} per orientation appended. */
    private final String key;

    /** The split kept. */
    private final SplitPane split;

    /** The number of items the divider positions belong to — with an item taken out, the dividers are others. */
    private int installed;

    /** Divider positions without a stored value — the split without a side only. */
    private final double[] defaults;

    /** The side item whose pixel size is kept, or null for divider positions. */
    private final Region side;

    /** The side's width bounds side by side. */
    private final Bounds sideBySide;

    /** The side's height bounds stacked — the side-by-side ones unless configured. */
    private final Bounds stacked;

    /** The width/height threshold to stack below; 0.0 without one ({@link Builder#install()} rejects a set 0). */
    private final double stackBelow;

    /** The quiet period after a drag; its end files the drag. */
    private final PauseTransition save = new PauseTransition(QUIET);

    /** True while the layout sets positions itself — gates the drag detection. */
    private boolean applying;

    /** True once the split's shape was measured — the first decision takes the bare threshold. */
    private boolean measured;

    /** The side size in effect: the stored (clamped) one, or the last filed drag. */
    private int filed;

    /** The side size the last drag left — what the save files, not a later resize's narrowing. */
    private double dragged;

    /** Split size after the last layout pass — a change at another split size is a resize, not a drag. */
    private double knownWidth;

    /** The height of {@link #knownWidth}'s layout pass. */
    private double knownHeight;

    /** The items' own minima at the last layout pass — with others the skin moves the dividers, not the user. */
    private List<Double> knownMinima;

    /** True once the application changed the items: their dividers are new. */
    private boolean itemsChanged;

    /** True while the after-layout check of a split size change waits on the FX queue. */
    private boolean afterLayoutQueued;


    /** Configures the layout of one split; {@link #install()} checks it and attaches. */
    public static final class Builder
    {
        private final TabletConfig tablet;
        private final String key;
        private final SplitPane split;
        private double[] defaults = new double[0];
        private Region side;
        private Side position;
        private Bounds sideBySide;
        private Bounds stacked;
        private boolean stacking;
        private double stackBelow;


        private Builder(TabletConfig tablet, String key, SplitPane split)
        {
            this.tablet = tablet;
            this.key = key;
            this.split = split;
        }


        /**
         * Divider positions (fractions) without a stored value, for the split without a side; fewer than dividers
         * (or none) divide the rest equally.
         *
         * @param defaults the default positions
         * @return this builder
         */
        public Builder dividers(double... defaults)
        {
            this.defaults = defaults.clone();
            return this;
        }


        /**
         * Keeps the pixel size of {@code side}, one of exactly two items, placed at {@code position}: its width
         * side by side, and — unless {@link #stackedSide} says otherwise — its height stacked. {@link #install()}
         * moves the side to {@code position}, and the layout owns the side's min, max and pref size along the
         * split's axis from then on.
         *
         * @param side      the side item, made not resizable with the split
         * @param position  where the side sits
         * @param min       smallest size a drag or a stored value yields
         * @param max       largest size a drag or a stored value yields
         * @param defaultPx size without a stored value
         * @return this builder
         */
        public Builder side(Region side, Side position, int min, int max, int defaultPx)
        {
            this.side = Objects.requireNonNull(side, "side");
            this.position = Objects.requireNonNull(position, "position");
            this.sideBySide = new Bounds(min, max, defaultPx);
            return this;
        }


        /**
         * The side's own height bounds while stacked.
         *
         * @param min       smallest height
         * @param max       largest height
         * @param defaultPx height without a stored value
         * @return this builder
         */
        public Builder stackedSide(int min, int max, int defaultPx)
        {
            this.stacked = new Bounds(min, max, defaultPx);
            return this;
        }


        /**
         * Stacks the items while the split's width/height is below {@code aspect} or they do not fit side by side;
         * without it, the orientation stays as the split has it. With it, {@link #install()} sets the split's min
         * width and height to 0 — unless the app set them — so the parent hands over its real area instead of one
         * floored at the items' minima; where even the stacked minima do not fit, the split clips.
         *
         * @param aspect the width/height threshold
         * @return this builder
         */
        public Builder stackBelowAspect(double aspect)
        {
            this.stacking = true;
            this.stackBelow = aspect;
            return this;
        }


        /**
         * Checks the configuration, attaches to the split and applies the stored layout once. Divider positions belong
         * to the items the split has now, or, with fewer than two, to those it is filled with next: while the
         * application takes one of them out or adds a further one, a drag is not filed.
         *
         * @return the installed layout
         * @throws IllegalArgumentException unless {@code side} is one of exactly two items with {@code 0 < min <=
         *                                      max}, divider defaults and stacked bounds go without resp. with a
         *                                      side, and the threshold is positive and finite
         */
        public SplitLayout install()
        {
            if (side != null) {
                if (split.getItems().size() != 2 || !split.getItems().contains(side))
                    throw new IllegalArgumentException("side must be one of exactly two split items");
                if (defaults.length > 0)
                    throw new IllegalArgumentException("divider defaults apply without a side only");
                sideBySide.check();
                if (stacked != null)
                    stacked.check();
            } else if (stacked != null)
                throw new IllegalArgumentException("stacked bounds need a side");
            if (stacking && !(stackBelow > 0.0 && Double.isFinite(stackBelow)))
                throw new IllegalArgumentException("need a positive, finite threshold, got " + stackBelow);
            return new SplitLayout(this);
        }
    }


    /** Size bounds of the side along one axis. */
    private record Bounds(int min, int max, int defaultPx) {
        void check()
        {
            if (min <= 0 || min > max)
                throw new IllegalArgumentException("need 0 < min <= max, got " + min + ".." + max);
        }


        int clamp(int px)
        {
            return Math.clamp(px, min, max);
        }
    }


    /**
     * Starts the layout of {@code split}, kept in the {@link Scope#DISPLAY} scope of {@code tablet}.
     *
     * @param tablet the configuration of the owning tablet
     * @param key    property key prefix: {@code key.h.i}/{@code key.v.i} (divider {@code i}), {@code key.h.side}/
     *                   {@code key.v.side} (side size), per orientation
     * @param split  the split to keep
     * @return the builder
     */
    public static Builder forDisplay(TabletConfig tablet, String key, SplitPane split)
    {
        return new Builder(tablet, key, split);
    }


    /** Places the side, attaches the listeners to the split and applies the stored layout. */
    private SplitLayout(Builder builder)
    {
        this.tablet = builder.tablet;
        this.key = builder.key;
        this.split = builder.split;
        this.defaults = builder.defaults;
        this.side = builder.side;
        this.sideBySide = builder.sideBySide;
        this.stacked = builder.stacked != null ? builder.stacked : builder.sideBySide;
        this.stackBelow = builder.stackBelow;
        if (stackBelow != 0.0) {
            /* the parent's real area — floored at the minima side by side, the items would always fit */
            if (split.getMinWidth() == Region.USE_COMPUTED_SIZE)
                split.setMinWidth(0.0);
            if (split.getMinHeight() == Region.USE_COMPUTED_SIZE)
                split.setMinHeight(0.0);
        }
        if (side != null) {
            int index = builder.position == Side.START ? 0 : 1;
            Node other = split.getItems().get(1 - split.getItems().indexOf(side));
            if (split.getItems().get(index) != side)
                split.getItems().setAll(index == 0 ? side : other, index == 0 ? other : side);
            SplitPane.setResizableWithParent(side, false);
            bound();
            side.widthProperty().addListener(sideResized(true));
            side.heightProperty().addListener(sideResized(false));
            /* a tab torn off keeps its hands off the dividers */
            split.getProperties().put(SplitLayout.class, this);
        } else {
            ChangeListener<Number> moved = (obs, o, n) -> {
                if (userDrag())
                    save.playFromStart();
            };
            split.getDividers().forEach((d) -> d.positionProperty().addListener(moved));
            split.getDividers().addListener((ListChangeListener<SplitPane.Divider>) change -> {
                while (change.next()) {
                    change.getRemoved().forEach((d) -> d.positionProperty().removeListener(moved));
                    change.getAddedSubList().forEach((d) -> d.positionProperty().addListener(moved));
                }
            });
        }
        installed = split.getItems().size();
        split.getItems().addListener((ListChangeListener<Node>) change -> {
            /* until the next after-layout check, the dividers move with the items */
            knownWidth = Double.NaN;
            itemsChanged = true;
            if (side == null)
                save.stop();
            queueAfterLayout();
        });
        knownMinima = minima();
        knownWidth = split.getWidth();
        knownHeight = split.getHeight();
        save.setOnFinished((e) -> {
            persist();

            /* a resize during the quiet period skipped its narrowing — lay out for the filed size now */
            if (side != null)
                layoutSide();
        });
        ChangeListener<Number> resized = (obs, o, n) -> {
            /* JDK-8127666: the first layout ignores the side's size — set it once the split has one */
            if (o.doubleValue() <= 0.0 && n.doubleValue() > 0.0 && !orient() && side != null)
                layoutSide();
            queueAfterLayout();
        };
        split.widthProperty().addListener(resized);
        split.heightProperty().addListener(resized);
        apply();
    }


    /**
     * Restores the stored layout of the current display — the class value, then the default where none is stored —
     * and drops a drag still in its quiet period. Call again from {@code onDisplayChange()}. A side the application
     * took out of the split has nothing to restore until it is back.
     */
    public void apply()
    {
        /* a drag still in its quiet period belongs to the previous display — never file it under this one */
        save.stop();
        if (!orient())
            restore();
    }


    /** True while the split lays its items out side by side. */
    private boolean horizontal()
    {
        return split.getOrientation() == Orientation.HORIZONTAL;
    }


    /** The side's bounds along the axis of the current orientation. */
    private Bounds bounds()
    {
        return horizontal() ? sideBySide : stacked;
    }


    /** The property key of {@code suffix} in the current orientation. */
    private String key(String suffix)
    {
        return key + (horizontal() ? ".h." : ".v.") + suffix;
    }


    /** True for a change at the split size of the last layout pass that the layout did not make itself. */
    private boolean userDrag()
    {
        double width = split.getWidth();
        double height = split.getHeight();
        if (applying || width <= 0.0 || height <= 0.0 || width != knownWidth || height != knownHeight)
            return false;
        if (minima().equals(knownMinima))
            return true;
        queueAfterLayout();
        return false;
    }


    /* The minima along the split's axis of the items but the side, whose bounds are the layout's own. */
    private List<Double> minima()
    {
        return split.getItems().stream().filter((item) -> item != side)
                .map((item) -> horizontal() ? item.minWidth(-1) : item.minHeight(-1)).toList();
    }


    /** Whether the side is one of two items — the application may have collapsed it. */
    private boolean sidePresent()
    {
        return split.getItems().size() == 2 && split.getItems().contains(side);
    }


    /* A change of the side's size along the split's axis, at an unchanged split size, is a drag. */
    private ChangeListener<Number> sideResized(boolean width)
    {
        return (obs, o, n) -> {
            if (width == horizontal() && sidePresent() && userDrag()) {
                dragged = n.doubleValue();
                save.playFromStart();
            }
        };
    }


    /* After this layout pass: a later change at this split size is a drag — one check per burst. */
    private void queueAfterLayout()
    {
        if (afterLayoutQueued)
            return;
        afterLayoutQueued = true;
        Platform.runLater(() -> {
            afterLayoutQueued = false;
            knownWidth = split.getWidth();
            knownHeight = split.getHeight();
            knownMinima = minima();
            if (installed < 2)
                installed = split.getItems().size(); // installed first, filled now
            boolean replaced = itemsChanged && split.getItems().size() == installed;
            itemsChanged = false;
            if (orient())
                return;
            if (side == null && replaced)
                restore();
            if (side != null && replaced && save.getStatus() == Animation.Status.RUNNING) {
                /* dragged right before the side was taken out: filed now, or its new divider passes for a drag */
                save.stop();
                persist();
            }
            if (side != null && save.getStatus() != Animation.Status.RUNNING)
                layoutSide(replaced);
        });
    }


    /** Stacks or unstacks the split by its own shape — true when it switched (and restored). */
    private boolean orient()
    {
        double width = split.getWidth();
        double height = split.getHeight();
        if (stackBelow == 0.0 || width <= 0.0 || height <= 0.0)
            return false;
        boolean horizontal = horizontal();
        double threshold = !measured ? stackBelow : stackBelow * (horizontal ? 1.0 - HYSTERESIS : 1.0 + HYSTERESIS);
        measured = true;
        boolean wide = width / height >= threshold && fitsSideBySide(width);
        if (wide == horizontal)
            return false;
        switchTo(wide);
        return true;
    }


    /* The minima side by side: the side's configured one (not its live one, reset while stacked), the others' own. */
    private boolean fitsSideBySide(double width)
    {
        Insets insets = split.getInsets();
        double needed = insets.getLeft() + insets.getRight() + dividerSize() * split.getDividers().size();
        for (Node item : split.getItems())
            needed += item == side ? sideBySide.min() : item.minWidth(-1);
        return needed <= width;
    }


    /** Switches the split's orientation, files a pending drag under the old one first, and restores the new one. */
    private void switchTo(boolean horizontal)
    {
        /* a drag still in its quiet period was made in the old orientation — file it there */
        if (save.getStatus() == Animation.Status.RUNNING) {
            save.stop();
            persist();
        }
        applying = true;
        try {
            split.setOrientation(horizontal ? Orientation.HORIZONTAL : Orientation.VERTICAL);
            if (side != null)
                bound();
            split.layout();
        } finally {
            applying = false;
        }

        /* side and divider changes up to the next after-layout check are the switch's, not a drag */
        knownWidth = Double.NaN;
        restore();
        queueAfterLayout();
    }


    /* The side's bounds along the split's axis; the other axis is the side's own again. */
    private void bound()
    {
        Bounds bounds = bounds();
        boolean horizontal = horizontal();
        side.setMinWidth(horizontal ? bounds.min() : Region.USE_COMPUTED_SIZE);
        side.setMaxWidth(horizontal ? bounds.max() : Region.USE_COMPUTED_SIZE);
        side.setPrefWidth(horizontal ? bounds.defaultPx() : Region.USE_COMPUTED_SIZE);
        side.setMinHeight(horizontal ? Region.USE_COMPUTED_SIZE : bounds.min());
        side.setMaxHeight(horizontal ? Region.USE_COMPUTED_SIZE : bounds.max());
        side.setPrefHeight(horizontal ? Region.USE_COMPUTED_SIZE : bounds.defaultPx());
    }


    /* The stored value of this orientation: the tab's own, else its type's last drag, else null. */
    private String stored(String suffix)
    {
        String value = tablet.getStringProperty(Scope.DISPLAY, key(suffix), null);
        return value != null ? value : tablet.getStringProperty(Scope.CLASS, key(suffix), null);
    }


    /** Applies the stored (or default) side size resp. divider positions of the current orientation. */
    private void restore()
    {
        if (side != null) {
            filed = bounds().clamp(parsePx(stored("side"), bounds().defaultPx()));
            layoutSide();
            return;
        }
        int n = split.getDividers().size();
        if (n == 0)
            return;
        double[] positions = new double[n];
        for (int i = 0; i < n; i++) {
            double fallback = i < defaults.length ? defaults[i] : (double) (i + 1) / (n + 1);
            positions[i] = Math.clamp(parseFraction(stored(Integer.toString(i)), fallback), 0.0, 1.0);
        }
        applying = true;
        split.setDividerPositions(positions);
        split.layout();

        /* the gate outlives the call: the skin re-derives the positions in the NEXT layout pass */
        Platform.runLater(() -> applying = false);
    }


    /*
     * Moves the divider so the side has its filed size — smaller, down to min, where the other item would drop
     * below its own minimum (the skin itself keeps a fixed side and clips the other item). Waits for the split's
     * first size (its size listeners call again).
     */
    private void layoutSide()
    {
        layoutSide(false);
    }


    /* {@code always}: the divider is new and the side still reports the size it had before it was taken out */
    private void layoutSide(boolean always)
    {
        if (!sidePresent())
            return;
        boolean horizontal = horizontal();
        Insets insets = split.getInsets();
        double inner = horizontal
                ? split.getWidth() - insets.getLeft() - insets.getRight()
                : split.getHeight() - insets.getTop() - insets.getBottom();
        if (inner <= 0.0)
            return;
        if (always)
            split.applyCss(); // a divider without its CSS yet has no size
        double dividerSize = dividerSize();
        int index = split.getItems().indexOf(side);
        Node other = split.getItems().get(1 - index);
        double otherMin = horizontal ? other.minWidth(-1) : other.minHeight(-1);
        double px = Math.max(bounds().min(), Math.min(filed, inner - dividerSize - otherMin));
        if (!always && Math.abs((horizontal ? side.getWidth() : side.getHeight()) - px) < 0.5)
            return; // the skin already kept it — no forced second layout per resize step
        applying = true;
        try {
            /* the divider position is its CENTER as a fraction of the inner length, from the start edge */
            double center = index == 0 ? px + dividerSize / 2.0 : inner - px - dividerSize / 2.0;
            split.setDividerPosition(0, center / inner);
            split.layout();
        } finally {
            applying = false;
        }
    }


    /* The divider thickness the skin lays out with — its prefWidth in both orientations, also before a first pass. */
    private double dividerSize()
    {
        for (Node child : split.getChildrenUnmodifiable())
            if (child.getStyleClass().contains("split-pane-divider") && child instanceof Region divider)
                return divider.prefWidth(-1);
        return 0.0;
    }


    /**
     * Files what the drag changed in this tab in DISPLAY and the whole layout, as start value of new tabs, in CLASS —
     * one write.
     */
    private void persist()
    {
        Map<String, String> current = new LinkedHashMap<>();
        if (side != null) {
            int px = bounds().clamp((int) Math.round(dragged));

            /* a gesture ending at the size in effect before it writes no file — also at a class or default size */
            if (px == filed)
                return;
            filed = px;
            current.put(key("side"), Integer.toString(px));
        } else {
            if (split.getItems().size() != installed)
                return;
            double[] positions = split.getDividerPositions();
            for (int i = 0; i < positions.length; i++)
                current.put(key(Integer.toString(i)), Double.toString(positions[i]));
        }

        /* a value equal to the tab's own one is no change; CLASS gets the whole vector, one a tab really had */
        Map<String, String> changed = new LinkedHashMap<>(current);
        changed.entrySet()
                .removeIf((e) -> e.getValue().equals(tablet.getStringProperty(Scope.DISPLAY, e.getKey(), null)));
        if (changed.isEmpty())
            return;
        tablet.inSaveBatch(() -> {
            changed.forEach((k, v) -> tablet.setStringProperty(Scope.DISPLAY, k, v));
            current.forEach((k, v) -> tablet.setStringProperty(Scope.CLASS, k, v));
        });
    }


    /** Files a drag still in its quiet period right now — package-private test seam (no wait). */
    void flushForTest()
    {
        if (save.getStatus() != Animation.Status.RUNNING)
            return;
        save.stop();
        persist();
    }


    /** Parses a stored side size; {@code fallback} for a missing, corrupt or non-positive entry. */
    private static int parsePx(String stored, int fallback)
    {
        if (stored == null)
            return fallback;
        try {
            int px = Integer.parseInt(stored.trim());
            return px > 0 ? px : fallback;
        } catch (NumberFormatException corrupt) {
            return fallback; // a corrupt entry falls back to the default size
        }
    }


    /** Parses a stored divider position; {@code fallback} for a missing, corrupt or non-finite entry. */
    private static double parseFraction(String stored, double fallback)
    {
        if (stored == null)
            return fallback;
        try {
            double position = Double.parseDouble(stored);

            /* NaN or Infinity is corrupt, too — NaN would pass the clamp */
            return Double.isFinite(position) ? position : fallback;
        } catch (NumberFormatException corrupt) {
            return fallback; // a corrupt entry falls back to the default division
        }
    }
}
