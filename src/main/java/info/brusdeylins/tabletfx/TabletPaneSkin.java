/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

// Imports
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.stream.Stream;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.beans.property.DoubleProperty;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.skin.TabPaneSkin;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.robot.Robot;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.SVGPath;
import javafx.stage.Stage;

/**
 * The TabletPaneSkin extends the JavaFX TabPaneSkin and adds the following features:
 *
 * <ul>
 * <li>Draggable Tabs to reorder the tabs.
 * <li>Draggable Tabs outside the window to create a new window with the dragged tab.
 * <li>A special "+" Tab behind all others, which opens the menu to create a new tab.
 * <li>A ContextMenu that is shown when the user clicks on the more button, which contains all
 * tabs except the plus tab.
 * </ul>
 *
 * @see TabPaneSkin
 * @author Matthias Brusdeylins
 */
class TabletPaneSkin extends TabPaneSkin
{

    // Logger
    private static final Logger log = System.getLogger(TabletPaneSkin.class.getName());

    // Marks a header as highlighted, in its properties
    private static final String HIGHLIGHT = "tabletfx.highlight";

    // The "+" tab, which opens the menu to add a new tab
    private Tab plusTab;

    // Reverts a selection of the plus tab and opens its menu
    private ChangeListener<Tab> plusTabSelected;

    // Coalesces queued "keep the plus tab last" retries (see ensurePlusTabAtEnd).
    private boolean plusTabRepositionPending;

    // The header the last drag-over highlighted — a move that keeps the insertion point restyles nothing
    private Node dragOverHeader;

    /**
     * An entry of the overflow menu, which follows the text and the disabled state of its tab.
     *
     * @see TabPaneSkin#TabMenuItem
     */
    static class TabMenuItem extends RadioMenuItem
    {
        Tab tab;

        private final InvalidationListener disableListener = (observable) -> setDisable(this.tab.isDisable());

        private WeakInvalidationListener weakDisableListener = new WeakInvalidationListener(disableListener);

        public TabMenuItem(final Tab tab)
        {
            super(tab.getText(), TabletPaneSkin.clone(tab.getGraphic()));
            this.tab = tab;
            setDisable(tab.isDisable());
            tab.disableProperty().addListener(weakDisableListener);
            textProperty().bind(tab.textProperty());
        }
    }

    /**
     * Creates a new TabletPaneSkin for the given TabPane.
     *
     * @param tabPane The TabPane to create the Skin for.
     */
    public TabletPaneSkin(TabPane tabPane)
    {
        super(tabPane);

        // Waits until all internal nodes are created and then attaches the event handlers.
        Platform.runLater(
                () -> {
                    // replaced by another skin before it was set up
                    if (this.getSkinnable() == null)
                        return;

                    // Drag-&-Drop-Eventhandlers
                    attachAllTabHandlers();
                    attachTabPaneDragDropHandlers();

                    attachOverflowMenu();
                    addPlusTab();
                });
    }


    /** Takes the plus tab along: the next skin brings its own. */
    @Override
    public void dispose()
    {
        TabletPane tabPane = (TabletPane) this.getSkinnable();
        if (tabPane == null)
            return;
        Tab own = plusTab;
        plusTab = null;
        if (own != null)
            tabPane.getSelectionModel().selectedItemProperty().removeListener(plusTabSelected);

        // first, or this skin would still animate the header of the plus tab away
        super.dispose();
        tabPane.getTabs().remove(own);
    }


    /**
     * VERY HACKY - this lets us 'duplicate' Label and ImageView nodes to be used in a Tab and the
     * tabs menu at the same time.
     *
     * @param n The Node to clone.
     * @return A clone of the Node, which is either an ImageView or a Label.
     * @see TabPaneSkin#clone(Node)
     */
    private static Node clone(Node n)
    {
        if (n == null) {
            return null;
        }
        if (n instanceof ImageView iv) {
            ImageView imageview = new ImageView();
            imageview.imageProperty().bind(iv.imageProperty());
            return imageview;
        }
        if (n instanceof Label l) {
            Label label = new Label(l.getText(), clone(l.getGraphic()));
            label.textProperty().bind(l.textProperty());
            return label;
        }
        return null;
    }


    /**
     * Returns the DisplaySupport.
     *
     * @return The DisplaySupport.
     */
    private DisplaySupport getSupport()
    {
        return ((TabletPane) getSkinnable()).getSupport();
    }


    /** A plus in a circle, 18 px in total, in the text color of its tab, so it follows every theme. */
    private static Node plusIcon()
    {
        SVGPath icon = new SVGPath();
        // an invisible 18 x 18 frame, the ring (outer and inner circle), the plus
        icon.setContent("M0 0ZM18 18Z M1.5 9a7.5 7.5 0 1 0 15 0a7.5 7.5 0 1 0-15 0Z M3 9a6 6 0 1 0 12 0a6 6 0 1 0-12 0Z"
                + " M8.25 5.25h1.5v3h3v1.5h-3v3h-1.5v-3h-3v-1.5h3Z");
        icon.setFillRule(FillRule.EVEN_ODD);
        icon.fillProperty().bind(icon.parentProperty()
                .flatMap(parent -> parent instanceof Labeled label ? label.textFillProperty() : null)
                .orElse(Color.BLACK));
        return icon;
    }


    /** Adds a special "+" Tab to the TabPane to create new tabs. */
    private void addPlusTab()
    {

        // create the plus tab
        plusTab = new Tab();

        plusTab.setGraphic(plusIcon());
        plusTab.setClosable(false);

        // css class to filter
        plusTab.getStyleClass().add("plus-tab");

        // add the plus tab to the tab pane
        this.getSkinnable().getTabs().add(plusTab);

        // add a click listener to the plus tab (if only one tab is available)
        Node plusHeader = getHeaderForTab(plusTab);
        if (plusHeader != null) {
            plusHeader.setOnMouseClicked(
                    e -> {
                        if (this.getSkinnable().getTabs().size() == 1)
                            showPlusTabMenu();
                    });
        }

        // listener: if the plus tab is selected, revert the selection and show the context menu.
        this.getSkinnable()
                .getSelectionModel()
                .selectedItemProperty()
                .addListener(
                        plusTabSelected = (obs, oldTab, selectedTab) -> {
                            if (selectedTab == plusTab
                                    && this.getSkinnable().getTabs().size() > 1) {
                                // Revert to the previously selected tab; if there was none (oldTab
                                // null), it was the plus tab itself or it left the pane, fall back to
                                // the first real tab so the pane never ends up with nothing selected.
                                boolean left = oldTab != null && !this.getSkinnable().getTabs().contains(oldTab);
                                Tab revertTo = oldTab != plusTab && !left ? oldTab : null;
                                if (revertTo == null)
                                    for (Tab candidate : this.getSkinnable().getTabs())
                                        if (candidate != plusTab) {
                                            revertTo = candidate;
                                            break;
                                        }
                                if (revertTo != null)
                                    this.getSkinnable().getSelectionModel().select(revertTo);
                                if (left)
                                    return; // no click: the pane chose the neighbour of the tab that left
                                // Deferred: the mouse release of the same click, or a focus handoff of the
                                // tab content, would hide a menu shown at once
                                Platform.runLater(this::showPlusTabMenu);
                            }
                        });

        // ensure that the plus tab is always at the end
        ensurePlusTabAtEnd();
    }


    /**
     * Ensures the plus tab stays the last tab. The move is deferred, as the tab list is unmodifiable
     * mid-change, and retried while the list is still locked. Queued retries are coalesced.
     */
    private void ensurePlusTabAtEnd()
    {
        if (this.getSkinnable() == null || plusTab == null)
            return; /* disposed, or not set up yet */
        ObservableList<Tab> tabs = this.getSkinnable().getTabs();
        if (!tabs.isEmpty() && tabs.get(tabs.size() - 1) == plusTab)
            return; /* already last — nothing to do */
        if (plusTabRepositionPending)
            return; /* a retry is already queued — coalesce */
        plusTabRepositionPending = true;
        Platform.runLater(this::repositionPlusTab);
    }


    /** One deferred attempt to move the plus tab to the end; reschedules itself if the list is locked. */
    private void repositionPlusTab()
    {
        plusTabRepositionPending = false;
        if (this.getSkinnable() == null || plusTab == null)
            return;
        ObservableList<Tab> tabs = this.getSkinnable().getTabs();
        if (!tabs.isEmpty() && tabs.get(tabs.size() - 1) == plusTab)
            return;
        try {
            tabs.remove(plusTab);
            tabs.add(plusTab);
        } catch (RuntimeException layoutLocked) {
            /* the tab list is momentarily unmodifiable mid-layout — try again next pulse */
            ensurePlusTabAtEnd();
            return;
        }

        // (re)attach the single-tab click handler to the freshly rebuilt plus header
        Node plusHeader = getHeaderForTab(plusTab);
        if (plusHeader != null && plusHeader.getOnMouseClicked() == null)
            plusHeader.setOnMouseClicked(
                    e -> {
                        if (this.getSkinnable().getTabs().size() == 1)
                            showPlusTabMenu();
                    });
    }


    /** Shows a ContextMenu that allows the user to select the new tab type. */
    private void showPlusTabMenu()
    {

        // the menu of the host's entries, or a placeholder without any
        ContextMenu menu = ((TabletPane) this.getSkinnable()).getPlusTabContextMenu();

        Node plusHeader = getHeaderForTab(plusTab);
        if (plusHeader != null) {
            menu.show(plusHeader, Side.BOTTOM, 0, 0);
            return;
        }

        // No header yet, right after the plus tab was repositioned: the "+" must not silently do nothing.
        // Anchor at the header region's trailing edge (where the plus tab sits) instead.
        Pane headers = getHeaderRegionForTabPane(this.getSkinnable());
        if (headers != null)
            menu.show(headers, Side.BOTTOM, headers.getWidth(), 0);
        else
            menu.show(this.getSkinnable(), Side.BOTTOM, 0, 0);
    }


    /**
     * Attaches the ContextMenu handler to the TabPane. This handler is responsible for showing the
     * context menu when the user clicks on the more button.
     */
    private void attachOverflowMenu()
    {

        TabPane tabPane = this.getSkinnable();
        tabPane.applyCss();
        tabPane.layout();

        // below this pane's own header area: a tab content with tabs of its own has such a button, too
        Pane tabHeaderArea = getHeaderAreaForTabPane(tabPane);
        if (tabHeaderArea == null)
            return;
        Pane overflowBtn = (Pane) tabHeaderArea.lookup(".control-buttons-tab .tab-down-button");
        if (overflowBtn != null) {
            // Override the default mouse click handler of the overflow button
            overflowBtn.setOnMouseClicked(
                    e -> {
                        // consume the event to prevent the default behavior and show the context
                        // menu
                        e.consume();
                        showCustomOverflowMenu(tabPane, overflowBtn);
                    });
        }
    }


    /**
     * Shows a custom ContextMenu for the TabPane, which contains all tabs except the plus tab.
     *
     * @param tabPane The TabPane to show the ContextMenu for.
     * @param anchor  The Node to anchor the ContextMenu to.
     */
    private void showCustomOverflowMenu(TabPane tabPane, Node anchor)
    {

        ContextMenu popup = new ContextMenu();
        ToggleGroup group = new ToggleGroup();
        Tab selectedTab = tabPane.getSelectionModel().getSelectedItem();

        for (final Tab tab : tabPane.getTabs()) {
            if (tab == plusTab)
                continue;
            TabMenuItem item = new TabMenuItem(tab);
            item.setToggleGroup(group);
            item.setSelected(tab == selectedTab);
            item.setOnAction(t -> getSkinnable().getSelectionModel().select(tab));
            popup.getItems().add(item);
        }

        // open the popup right below the button
        popup.show(anchor, Side.BOTTOM, 0, 0);
    }


    /**
     * Attaches the Drag-&-Drop-Eventhandlers to the headers of the TabPane. The handlers are
     * attached to the headersRegion of the tabHeaderArea. New headers are also observed and the
     * handlers are attached to them.
     */
    private void attachAllTabHandlers()
    {
        try {
            // get the headersRegion from this tabPane with all its tabs (headers)
            Pane headersRegion = getHeaderRegionForTabPane(this.getSkinnable());

            // Attach the handlers to the headers
            if (headersRegion != null) {

                // handlers for all existing headers
                for (Node header : headersRegion.getChildrenUnmodifiable()) {
                    attachTabDragDropHandlers(header);
                }

                // listen for new / removed headers (tabs) and manage the handlers
                headersRegion
                        .getChildrenUnmodifiable()
                        .addListener(
                                (ListChangeListener<Node>) change -> {
                                    while (change.next()) {
                                        // added headers
                                        if (change.wasAdded()) {
                                            for (Node added : change.getAddedSubList()) {
                                                attachTabDragDropHandlers(added);
                                            }
                                        }

                                        // removed headers
                                        if (change.wasRemoved()) {
                                            for (Node removed : change.getRemoved()) {
                                                detachTabDragDropHandlers(removed);
                                            }
                                        }
                                    }
                                    ensurePlusTabAtEnd();
                                });
            }

        } catch (Exception ex) {
            log.log(Level.ERROR, "TabletPaneSkin: failed to attach tab handlers", ex);
        }
    }


    /**
     * Takes a picture of a header without resizing the window content: JavaFX first sizes the root of a scene that was
     * set into a window already showing to its preferred size, within its minimum and maximum. All of them are the
     * current size meanwhile.
     *
     * @param header The header to take the picture of
     * @return the picture, null if the size of the scene root cannot be held
     */
    private static WritableImage snapshotInPlace(Node header)
    {
        if (!(header.getScene().getRoot() instanceof Region root))
            return null;

        List<DoubleProperty> widths = List.of(root.minWidthProperty(), root.prefWidthProperty(),
                root.maxWidthProperty());
        List<DoubleProperty> heights = List.of(root.minHeightProperty(), root.prefHeightProperty(),
                root.maxHeightProperty());
        if (Stream.concat(widths.stream(), heights.stream()).anyMatch(DoubleProperty::isBound))
            return null;

        List<Double> hostWidths = widths.stream().map(DoubleProperty::get).toList();
        List<Double> hostHeights = heights.stream().map(DoubleProperty::get).toList();
        SnapshotParameters params = new SnapshotParameters();
        params.setFill(Color.TRANSPARENT);
        try {
            widths.forEach((width) -> width.set(root.getWidth()));
            heights.forEach((height) -> height.set(root.getHeight()));
            return header.snapshot(params, null);
        } finally {
            for (int i = 0; i < widths.size(); i++) {
                widths.get(i).set(hostWidths.get(i));
                heights.get(i).set(hostHeights.get(i));
            }
        }
    }


    /**
     * Attaches the required Drag-&-Drop-Eventhandlers to a single header. A header without a tab and
     * the one of the plus tab start no drag.
     *
     * @param header The header to attach the handlers to.
     */
    private void attachTabDragDropHandlers(Node header)
    {

        // Attach the DragDetected-Handler to the header
        header.setOnDragDetected(
                event -> {
                    Tab associatedTab = getTabForHeader((Node) event.getSource());
                    if (associatedTab == null)
                        return;

                    // don't drag the plus tab
                    if (associatedTab == plusTab)
                        return;

                    // remember the dragged tab instance and the source TabPane
                    getSupport().setDraggedTab(associatedTab);
                    getSupport().setSourceTabPane((TabletPane) this.getSkinnable());

                    // Create a snapshot image as Drag View
                    WritableImage dragImage = snapshotInPlace(header);

                    // starts the Drag operation
                    Dragboard db = header.startDragAndDrop(TransferMode.MOVE);
                    if (db == null) {
                        event.consume();
                        return;
                    }

                    // sets the Drag View – we center it
                    if (dragImage != null)
                        db.setDragView(dragImage, dragImage.getWidth() / 2, dragImage.getHeight() / 2);

                    // make the header (tab) transparent
                    setDraggedTabOpacity(0.2);

                    // A dragboard cannot carry a Tab: the support holds it, and the dragboard gets the id of the
                    // group in a custom format, which other applications can't handle
                    ClipboardContent content = new ClipboardContent();
                    content.put(getSupport().getDataFormat(), getSupport().getDragGroupID());
                    db.setContent(content);

                    event.consume();
                });

        // The DragDone-Handler ends a drag no tab bar took: outside the window it came from, the tab gets
        // a window of its own
        header.setOnDragDone(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // if the drop was not completed
                    if (!event.isDropCompleted()) {

                        TabletPane sourceTabPane = getSupport().getSourceTabPane();
                        if (sourceTabPane == null)
                            return;

                        // remove the highlight from all headers
                        resetAllHeaderStyles(sourceTabPane);

                        // remove transparency from tab
                        setDraggedTabOpacity(1.0);

                        // get the source stage
                        Stage sourceStage = (Stage) sourceTabPane.getScene().getWindow();
                        if (sourceStage != null) {

                            // get the current mouse position — DRAG_DONE reports 0, 0 as its screen
                            // position, and the FX robot spares the FX thread the AWT start-up freeze
                            Point2D mousePos = new Robot().getMousePosition();
                            double lastDragScreenX = mousePos.getX();
                            double lastDragScreenY = mousePos.getY();

                            // get the source stage position and size
                            double stageX = sourceStage.getX();
                            double stageY = sourceStage.getY();
                            double stageWidth = sourceStage.getWidth();
                            double stageHeight = sourceStage.getHeight();

                            // if dropped outside the source window, create a new window with
                            // the dragged tab
                            if (lastDragScreenX < stageX
                                    || lastDragScreenX > stageX + stageWidth
                                    || lastDragScreenY < stageY
                                    || lastDragScreenY > stageY + stageHeight) {

                                TabTearOff.tearOff(sourceTabPane, lastDragScreenX, lastDragScreenY);
                            }
                        }

                        getSupport().removeDraggedTab();
                        getSupport().removeSourceTabPane();
                    }

                    event.consume();
                });
    }


    /** detach handlers from header */
    private void detachTabDragDropHandlers(Node header)
    {
        header.setOnDragDetected(null);
        header.setOnDragDone(null);
    }


    /**
     * Attaches global DragOver-/DragDropped-Handlers to the tabHeaderArea to move the tabs during
     * the drag operation.
     */
    private void attachTabPaneDragDropHandlers()
    {

        Pane tabHeaderArea = getHeaderAreaForTabPane(this.getSkinnable());
        if (tabHeaderArea == null)
            return;

        // Global DragEntered-Handler (from outside the TabPane)
        tabHeaderArea.setOnDragEntered(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // Visuals
                    TabletPane myTabPane = (TabletPane) this.getSkinnable();

                    setDraggedTabOpacity(0.2);
                    resetAllHeaderStyles(myTabPane);
                    event.consume();
                });

        // Global DragExited-Handler (outside the TabPane)
        tabHeaderArea.setOnDragExited(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // Visuals
                    TabletPane myTabPane = (TabletPane) this.getSkinnable();

                    setDraggedTabOpacity(1.0);
                    resetAllHeaderStyles(myTabPane);
                    event.consume();
                });

        // Global DragOver-Handler (inside the TabPane)
        tabHeaderArea.setOnDragOver(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // my tabPane will always be the new source tabPane
                    TabletPane myTabPane = (TabletPane) this.getSkinnable();

                    // Transform scene coordinates to local coordinates of headersRegion
                    Pane myHeadersRegion = getHeaderRegionForTabPane(myTabPane);
                    if (myHeadersRegion == null)
                        return;

                    Point2D localPoint = myHeadersRegion.sceneToLocal(event.getSceneX(), event.getSceneY());
                    double mouseX = localPoint.getX();

                    // calculate the new index of the dragged tab
                    int newIndex = computeInsertionIndex(myHeadersRegion, mouseX);

                    // the header at the new position — past the last one, the last one
                    List<Node> headers = liveHeaders(myHeadersRegion);
                    if (headers.isEmpty())
                        return;
                    Node target = headers.get(newIndex < headers.size() ? newIndex : headers.size() - 1);

                    // move the highlight only when the position changed or a reset took it away — restyling
                    // every header re-applies their CSS at the rate of the mouse moves
                    if (target != dragOverHeader || !isHighlighted(target)) {
                        resetAllHeaderStyles(myTabPane);
                        highlightHeader(target);
                        dragOverHeader = target;
                    }

                    event.acceptTransferModes(TransferMode.MOVE);
                    event.consume();
                });

        // Global Drag dropped Handler (inside the TabPane, beside the tabs or in the strip above them)
        tabHeaderArea.setOnDragDropped(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    if (!event.isDropCompleted())
                        dropOnTabs(event.getSceneX(), event.getSceneY());

                    event.setDropCompleted(true);
                    event.consume();
                });
    }


    /**
     * Drops the dragged tab on the tab bar of this pane, at the position under the pointer: beside the tabs, behind the
     * last one.
     *
     * @param sceneX the scene x of the drop
     * @param sceneY the scene y of the drop
     */
    void dropOnTabs(double sceneX, double sceneY)
    {
        TabletPane target = (TabletPane) this.getSkinnable();
        Pane headersRegion = getHeaderRegionForTabPane(target);
        if (headersRegion != null)
            dropAt(computeInsertionIndex(headersRegion, headersRegion.sceneToLocal(sceneX, sceneY).getX()));
    }


    /* Moves the dragged tab in front of the tab at {@code position} of this pane and ends the drag. */
    private void dropAt(int position)
    {
        TabletPane target = (TabletPane) this.getSkinnable();
        Tab tab = getSupport().getDraggedTab();

        // the window that holds the tab now: closed or moved while it was dragged, it left the one it came from
        TabletPane source = tab != null && tab.getTabPane() instanceof TabletPane holder ? holder : null;
        resetAllHeaderStyles(target);
        setDraggedTabOpacity(1.0);

        if (source != null) {
            // -1 for a tab of another window; the tab itself does not count for its new position
            int current = target.getTabs().indexOf(tab);
            int index = current >= 0 && current < position ? position - 1 : position;

            // a window left by its only tab must not close before the tab has arrived, in the same window even
            boolean suspended = source.suspendAutoClose(true);
            try {
                if (index != current) {
                    source.takeOff(tab);
                    target.getTabs().add(Math.min(index, target.getTabs().size()), tab);
                }
            } finally {
                source.suspendAutoClose(suspended);
            }

            target.moveTabConfigFromPane(tab, source);
            target.getSelectionModel().select(tab);
            source.checkEmptyAndClose();
        }
        getSupport().removeDraggedTab();
        getSupport().removeSourceTabPane();
    }


    /**
     * Whether {@code dragboard} carries a tab drag of this window group. The data format is unique to the
     * group and carries nothing but its id, so its presence decides — without reading the payload back
     * from the dragboard at the rate of the mouse moves.
     */
    private boolean isDragOfThisGroup(Dragboard dragboard)
    {
        return dragboard.hasContent(getSupport().getDataFormat());
    }


    /**
     * Calculates the desired insertion index within headersRegion based on the mouse position. It
     * iterates over the children of headersRegion to determine the insertion index based on the
     * horizontal midpoints of the real headers / tabs.
     *
     * @param headersRegion The Pane containing the tab headers.
     * @param mouseX        The current mouse position (relative to headersRegion).
     * @return the new index of the dragged tab.
     */
    private int computeInsertionIndex(Pane headersRegion, double mouseX)
    {
        int index = 0;
        boolean mirrored = isMirrored();

        // now find the new index
        for (Node node : liveHeaders(headersRegion)) {

            // get the bounds of the current node
            Bounds bounds = node.getBoundsInParent();
            double midX = bounds.getMinX() + bounds.getWidth() / 2.0;

            // if the mouse is past the tab's horizontal midpoint, the insertion index moves past it
            if (mirrored ? mouseX < midX : mouseX > midX) {
                index++;
            }
        }

        return index;
    }


    /* Whether the skin of JavaFX lays the headers out from the far end: it turns the tab bar of these sides. */
    private boolean isMirrored()
    {
        Side side = this.getSkinnable().getSide();
        return side == Side.BOTTOM || side == Side.LEFT;
    }


    /* The headers of the open tabs in their order — the one of a closed tab stays while it animates away. */
    private List<Node> liveHeaders(Pane headersRegion)
    {
        return headersRegion.getChildren().stream()
                .filter((header) -> header.getProperties().get(Tab.class) instanceof Tab tab
                        && tab.getTabPane() == this.getSkinnable())
                .toList();
    }


    /**
     * Sets the opacity of the header of the actively dragged tab, which must be in the current
     * source TabPane.
     *
     * @param opacity The opacity to set.
     */
    private void setDraggedTabOpacity(double opacity)
    {

        Tab tab = getSupport().getDraggedTab();
        if (tab == null)
            return;

        Pane headersRegion = getHeaderRegionForTabPane(getSupport().getSourceTabPane());
        if (headersRegion == null)
            return;

        // of the source pane, which can be another window's
        for (Node header : headersRegion.getChildrenUnmodifiable())
            if (header.getProperties().get(Tab.class) == tab)
                header.setOpacity(opacity);
    }


    /**
     * Converts a JavaFX Color to a web color string.
     *
     * @param color The JavaFX Color to convert.
     * @return The web color string.
     */
    private String toWebColor(Color color)
    {
        int red = (int) Math.round(color.getRed() * 255);
        int green = (int) Math.round(color.getGreen() * 255);
        int blue = (int) Math.round(color.getBlue() * 255);
        int alpha = (int) Math.round(color.getOpacity() * 255);
        return String.format("#%02X%02X%02X%02X", red, green, blue, alpha);
    }


    /**
     * Highlights the border of a given header the dragged tab lands at, on top of the style the host gave its tab.
     *
     * @param header The header to highlight.
     */
    private void highlightHeader(Node header)
    {
        String own = ownStyle(header);
        String color = toWebColor(((TabletPane) this.getSkinnable()).getDragColor());
        header.getProperties().put(HIGHLIGHT, true);
        header.setStyle((own.isEmpty() || own.endsWith(";") ? own : own + ";")
                + (isMirrored()
                        ? "-fx-border-color: transparent " + color + " transparent transparent"
                                + "; -fx-border-width: 0 2px 0 0;"
                        : "-fx-border-color: transparent transparent transparent " + color
                                + "; -fx-border-width: 0 0 0 2px;"));
    }


    /** Whether {@code header} still carries the highlight — a reset of any skin takes it away. */
    private boolean isHighlighted(Node header)
    {
        return header.getProperties().containsKey(HIGHLIGHT);
    }


    /**
     * Takes the highlight off a given header.
     *
     * @param header The header to reset the style for.
     */
    private void resetHeaderStyle(Node header)
    {
        if (header.getProperties().remove(HIGHLIGHT) != null)
            header.setStyle(ownStyle(header));
    }


    /* The style the host gave the tab of a header: the skin of JavaFX shows it on the header. */
    private static String ownStyle(Node header)
    {
        return header.getProperties().get(Tab.class) instanceof Tab tab && tab.getStyle() != null
                ? tab.getStyle().strip()
                : "";
    }


    /** Reset all headers to their default style. */
    private void resetAllHeaderStyles(TabletPane tabPane)
    {

        if (tabPane == null)
            return;

        // no header of this skin is highlighted afterwards — nor is a removed one held on to
        if (tabPane == this.getSkinnable())
            dragOverHeader = null;

        Pane headersRegion = getHeaderRegionForTabPane(tabPane);
        if (headersRegion == null)
            return;

        for (Node header : headersRegion.getChildren()) {
            resetHeaderStyle(header);
        }
    }


    /**
     * Returns the headers area as Pane of a given TabPane. The header area contains the region with
     * the headers of the TabPane and is responsible for painting all tabs.
     *
     * @param tabPane The TabPane to get the headersPane from.
     * @return The Pane containing the headers of the TabPane, or null if the TabPane has none.
     * @see TabPane
     * @see TabPaneSkin
     */
    private Pane getHeaderAreaForTabPane(TabPane tabPane)
    {
        // Only the direct children: a lookup() would descend into the selected tab's content and could
        // find the header area of a tab pane nested there
        for (Node child : tabPane.getChildrenUnmodifiable())
            if (child instanceof Pane pane && pane.getStyleClass().contains("tab-header-area"))
                return pane;

        log.log(Level.ERROR,
                "Could not find the tab-header-area in the TabPane. This may cause issues with the TabletPaneSkin.");
        return null;
    }


    /**
     * Returns the Headers Region of a given TabPane. The headersRegion is the parent of all headers
     * in the TabPane. The headers are the draggable areas of the tabs in the TabPane.
     *
     * @param tabPane The TabPane to get the headersRegion from.
     * @return The headersRegion of the TabPane, or null if the TabPane has none.
     * @see TabPane
     * @see TabPaneSkin
     */
    private Pane getHeaderRegionForTabPane(TabPane tabPane)
    {
        Pane tabHeaderArea = getHeaderAreaForTabPane(tabPane);

        if (tabHeaderArea == null)
            return null;
        Pane result = (Pane) tabHeaderArea.lookup(".tab-header-area .headers-region");
        if (result == null) {
            log.log(Level.ERROR,
                    "Could not find the headers-region in the TabPane. This may cause issues with the TabletPaneSkin.");
        }

        return result;
    }


    /**
     * finds the Tab for a given header. Returns null if no Tab is found (e.g. for the
     * DropDown-Button).
     *
     * @param header The header to find the Tab for.
     * @return The Tab for the given header. Null if no Tab is found and given header belongs not to
     *         a Tab.
     */
    private Tab getTabForHeader(Node header)
    {

        TabPane tabPane = getSkinnable();
        Pane headersRegion = getHeaderRegionForTabPane(tabPane);
        if (headersRegion == null)
            return null;

        // the skin of JavaFX files the tab with its header
        return headersRegion.getChildren().contains(header)
                && header.getProperties().get(Tab.class) instanceof Tab tab
                && tabPane.getTabs().contains(tab) ? tab : null;
    }


    /**
     * Returns the header of a given Tab.
     *
     * @param tab The Tab to get the header from.
     * @return The header of the Tab.
     */
    private Node getHeaderForTab(Tab tab)
    {

        TabPane tabPane = getSkinnable();
        Pane headersRegion = getHeaderRegionForTabPane(tabPane);
        if (headersRegion == null)
            return null;

        for (Node header : headersRegion.getChildren())
            if (tab != null && header.getProperties().get(Tab.class) == tab)
                return header;
        return null;
    }
}
