/*
 * TabletFX - multi-window tab framework for JavaFX applications
 * Copyright (c) 2023-2026 Matthias Brusdeylins <matthias@brusdeylins.info>
 * Licensed under Apache 2.0 <https://spdx.org/licenses/Apache-2.0>
 */
package info.brusdeylins.tabletfx;

// Imports
import java.lang.invoke.MethodHandles;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.beans.WeakInvalidationListener;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.skin.TabPaneSkin;
import javafx.scene.image.ImageView;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.kordamp.ikonli.javafx.FontIcon;
import org.kordamp.ikonli.materialdesign2.MaterialDesignP;

/**
 * The TabletPaneSkin extends the JavaFX TabPaneSkin and adds the following features:
 *
 * <ul>
 * <li>Traggable Tabs to reorder the tabs.
 * <li>Traggable Tabs outside the window to create a new window with the dragged tab.
 * <li>A special "+" Tab to create new tabs, which is shown when the user clicks on it or when the
 * user selects it.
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
    private static final Logger log = LogManager.getLogger(MethodHandles.lookup().lookupClass());

    // The Button to add a new tab.
    private Tab plusTab;

    // Coalesces queued "keep the plus tab last" retries (see ensurePlusTabAtEnd).
    private boolean plusTabRepositionPending;

    // The header the last drag-over highlighted — a move that keeps the insertion point restyles nothing
    private Node dragOverHeader;

    /**
     * The ContextMenu that is shown when the user clicks on the more button. It contains all tabs
     * except the plus tab.
     *
     * @see TabPaneSkin#TabMenuItem
     */
    class TabMenuItem extends RadioMenuItem
    {
        Tab tab;

        private InvalidationListener disableListener = new InvalidationListener() {
            @Override
            public void invalidated(Observable o)
            {
                setDisable(tab.isDisable());
            }
        };

        private WeakInvalidationListener weakDisableListener = new WeakInvalidationListener(disableListener);

        public TabMenuItem(final Tab tab)
        {
            super(tab.getText(), TabletPaneSkin.clone(tab.getGraphic()));
            this.tab = tab;
            setDisable(tab.isDisable());
            tab.disableProperty().addListener(weakDisableListener);
            textProperty().bind(tab.textProperty());
        }


        public Tab getTab()
        {
            return tab;
        }


        public void dispose()
        {
            textProperty().unbind();
            tab.disableProperty().removeListener(weakDisableListener);
            tab = null;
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
                    // Drag-&-Drop-Eventhandlers
                    attachAllTabHandlers();
                    attachTabPaneDragDropHandlers();

                    // addAddTabButton();
                    attachOverflowMenu();
                    addPlusTab();
                });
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
        if (n instanceof ImageView) {
            ImageView iv = (ImageView) n;
            ImageView imageview = new ImageView();
            imageview.imageProperty().bind(iv.imageProperty());
            return imageview;
        }
        if (n instanceof Label) {
            Label l = (Label) n;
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


    /** Adds a special "+" Tab to the TabPane to create new tabs. */
    private void addPlusTab()
    {

        // create the plus tab
        plusTab = new Tab();

        plusTab.setGraphic(new FontIcon(MaterialDesignP.PLUS_CIRCLE_OUTLINE));
        plusTab.setClosable(false);

        // no content;
        plusTab.setContent(null);

        // css class to filter
        plusTab.getStyleClass().add("plus-tab");

        // add the plus tab to the tab pane
        this.getSkinnable().getTabs().add(plusTab);

        // add a click listener to the plus tab (if ony one tab is available)
        Node PlusHeader = getHeaderForTab(plusTab);
        if (PlusHeader != null) {
            PlusHeader.setOnMouseClicked(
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
                        (obs, oldTab, selectedTab) -> {
                            if (selectedTab == plusTab
                                    && this.getSkinnable().getTabs().size() > 1) {
                                // Revert to the previously selected tab; if there was none (oldTab
                                // null) or it was the plus tab itself, fall back to the first real
                                // tab so the pane never ends up with nothing selected.
                                Tab revertTo = (oldTab != null && oldTab != plusTab) ? oldTab : null;
                                if (revertTo == null)
                                    for (Tab candidate : this.getSkinnable().getTabs())
                                        if (candidate != plusTab) {
                                            revertTo = candidate;
                                            break;
                                        }
                                if (revertTo != null)
                                    this.getSkinnable().getSelectionModel().select(revertTo);
                                // Show on the NEXT pulse: a synchronous show inside the click handler
                                // gets auto-hidden by the same click's mouse-release (and by a focus
                                // handoff from heavy content like the script editor). Deferred, the
                                // menu opens cleanly and takes focus itself.
                                Platform.runLater(this::showPlusTabMenu);
                            }
                        });

        // ensure that the plus tab is always at the end
        ensurePlusTabAtEnd();
    }


    /**
     * Ensures the plus tab stays the last tab. The move is deferred onto the FX pulse (the tab
     * list is unmodifiable mid-change) and — crucially — RETRIED on the next pulse when the list
     * is still layout-locked, instead of failing silently. A single lost reposition used to leave
     * the plus tab stranded before a content tab (heavy async content like the script editor hit
     * that window reliably), which broke the "+" click. Queued retries are coalesced.
     */
    private void ensurePlusTabAtEnd()
    {
        ObservableList<Tab> tabs = this.getSkinnable().getTabs();
        if (tabs.isEmpty() || tabs.get(tabs.size() - 1) == plusTab)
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
        ObservableList<Tab> tabs = this.getSkinnable().getTabs();
        if (tabs.isEmpty() || tabs.get(tabs.size() - 1) == plusTab)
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

        // get the context menu per factory, must be registered in the TabletPane
        ContextMenu menu = ((TabletPane) this.getSkinnable()).getPlusTabContextMenu();
        if (menu == null)
            return;

        Node plusHeader = getHeaderForTab(plusTab);
        if (plusHeader != null) {
            menu.show(plusHeader, Side.BOTTOM, 0, 0);
            return;
        }

        // getHeaderForTab matches header nodes to tabs BY INDEX, which is unreliable after the
        // plus tab is repositioned / restored (the headers region can hold a different count or
        // order than the tab list) — it then returns null and the "+" silently does nothing.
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

        Pane overflowBtn = (Pane) tabPane.lookup(".tab-header-area .control-buttons-tab .tab-down-button");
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
        ObservableList<RadioMenuItem> menuitems = FXCollections.<RadioMenuItem>observableArrayList();

        for (final Tab tab : tabPane.getTabs()) {
            if (tab == plusTab)
                continue; // Plus-Tab überspringen
            TabMenuItem item = new TabMenuItem(tab);
            item.setToggleGroup(group);
            item.setOnAction(t -> getSkinnable().getSelectionModel().select(tab));
            menuitems.add(item);
        }
        // Popup direkt am Button öffnen
        popup.getItems().addAll(menuitems);

        Tab selectedTab = getSkinnable().getSelectionModel().getSelectedItem();
        for (MenuItem mi : popup.getItems()) {
            TabMenuItem tmi = (TabMenuItem) mi;
            if (tmi.getTab().equals(selectedTab)) {
                tmi.setSelected(true);
                break;
            }
        }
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
            log.error("TabletPaneSkin: failed to attach tab handlers", ex);
        }
    }


    /**
     * Attaches the required Drag-&-Drop-Eventhandlers to a single header. If no associated tab is
     * found or the tab is not closable, the node is ignored.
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
                    SnapshotParameters params = new SnapshotParameters();
                    params.setFill(javafx.scene.paint.Color.TRANSPARENT);
                    javafx.scene.image.WritableImage dragImage = header.snapshot(params, null);

                    // stars the Drag operation
                    Dragboard db = header.startDragAndDrop(TransferMode.MOVE);
                    if (db == null) {
                        event.consume();
                        return;
                    }

                    // sets the Drag View – we center it
                    db.setDragView(dragImage, dragImage.getWidth() / 2, dragImage.getHeight() / 2);

                    // make the header (tab) transparent
                    setTraggedTabOpacity(0.2);

                    // Dragboard must have some content, but we need it to be a Tab, which isn't
                    // supported
                    // so we store it in a local variable and just put arbitrary content in the
                    // dragbaord:
                    // A custom text format, so other applications can't handle it
                    ClipboardContent content = new ClipboardContent();
                    content.put(getSupport().getDataFormat(), getSupport().getDragGroupID());
                    db.setContent(content);

                    event.consume();
                });

        // The DragDone-Handler if a drag operation is dropped inside the TabPane
        header.setOnDragDropped(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // if the drop was not completed
                    if (!event.isDropCompleted()) {

                        TabletPane sourceTabPane = getSupport().getSourceTabPane();
                        if (sourceTabPane == null)
                            return;

                        Pane sourceHeadersRegion = getHeaderRegionForTabPane(sourceTabPane);
                        if (sourceHeadersRegion == null)
                            return;

                        TabletPane myTabPane = (TabletPane) this.getSkinnable();
                        if (myTabPane == null)
                            return;

                        Pane myHeadersRegion = getHeaderRegionForTabPane(myTabPane);
                        if (myHeadersRegion == null)
                            return;

                        // remove the highlight from all headers
                        resetAllHeaderStyles(myTabPane);

                        // remove transparency from tab
                        setTraggedTabOpacity(1.0);

                        // get the source stage
                        Stage myStage = (Stage) myTabPane.getScene().getWindow();
                        if (myStage != null) {

                            // get the new index of the dragged tab
                            Point2D localPoint = sourceHeadersRegion.sceneToLocal(
                                    event.getSceneX(), event.getSceneY());
                            double mouseX = localPoint.getX();
                            int newIndex = computeInsertionIndex(myHeadersRegion, mouseX);

                            // move the dragged tab to the new position
                            Tab draggedTab = getSupport().getDraggedTab();
                            if (draggedTab != null) {
                                ObservableList<Tab> sourceTabs = sourceTabPane.getTabs();
                                ObservableList<Tab> myTabs = myTabPane.getTabs();

                                int currentIndex = myTabs.indexOf(
                                        draggedTab); // can be -1 if not in the list,
                                // because it is an other
                                // TabPane
                                if (currentIndex == -1) {
                                    currentIndex--; // make it -2 if not in the list
                                }

                                if (currentIndex != newIndex
                                        && currentIndex != newIndex
                                                - 1) { // only if not entering the same
                                    // position (left and right
                                    // side
                                    // of the tab)

                                    if (currentIndex < newIndex && currentIndex != -2) {
                                        newIndex--;
                                    }

                                    sourceTabs.remove(draggedTab);
                                    sourceTabPane.checkEmptyAndClose();

                                    if (newIndex >= myTabs.size()) {
                                        myTabs.add(draggedTab);
                                    } else {
                                        myTabs.add(newIndex, draggedTab);
                                    }
                                }

                                // move the configuration of the tab from the source TabPane to
                                // the target TabPane
                                myTabPane.moveTabConfigFromPane(draggedTab, sourceTabPane);

                                // select the tab again
                                myTabPane.getSelectionModel().select(draggedTab);
                            }
                        }

                        getSupport().removeDraggedTab();
                        getSupport().removeSourceTabPane();
                    }

                    event.setDropCompleted(true);

                    event.consume();
                });

        // The DragDone-Handler if a drag operation is done outside the window (never called inside
        // the
        // window)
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
                        setTraggedTabOpacity(1.0);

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
        header.setOnDragDropped(null);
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

        // Globaler DragEntered-Handler (from outside the TabPane)
        tabHeaderArea.setOnDragEntered(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // Visuals, if needed (not null)
                    TabletPane myTabPane = (TabletPane) this.getSkinnable();
                    if (myTabPane == null)
                        return;

                    setTraggedTabOpacity(0.2);
                    resetAllHeaderStyles(myTabPane);
                    event.consume();
                });

        // Globaler DragExited-Handler (outside the TabPane)
        tabHeaderArea.setOnDragExited(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // Visuals, if needed (not null)
                    TabletPane myTabPane = (TabletPane) this.getSkinnable();
                    if (myTabPane == null)
                        return;

                    setTraggedTabOpacity(1.0);
                    resetAllHeaderStyles(myTabPane);
                    event.consume();
                });

        // Globaler DragOver-Handler (inside the TabPane)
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
                    ObservableList<Node> headers = myHeadersRegion.getChildren();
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

        // Globaler Drag dropped Handler (inside the TabPane, outside the tabs)
        tabHeaderArea.setOnDragDropped(
                event -> {

                    // accept only a drag of this window group
                    if (!isDragOfThisGroup(event.getDragboard()))
                        return;

                    // if the drop was not completed
                    if (!event.isDropCompleted()) {

                        TabletPane sourceTabPane = getSupport().getSourceTabPane();
                        if (sourceTabPane == null)
                            return;

                        TabletPane myTabPane = (TabletPane) this.getSkinnable();
                        if (myTabPane == null)
                            return;

                        // remove the highlight from all headers
                        resetAllHeaderStyles(myTabPane);

                        // get the dragging tab
                        Tab draggedTab = getSupport().getDraggedTab();
                        if (draggedTab != null) {

                            // remove transparency tragged from tab
                            setTraggedTabOpacity(1.0);

                            // move the configuration of the tab from the source TabPane to the
                            // target TabPane
                            myTabPane.moveTabConfigFromPane(draggedTab, sourceTabPane);

                            // adds the dragged tab to the last position, because it was dropped
                            // outside the
                            // tabs, but in the TabPane
                            ObservableList<Tab> sourceTabs = sourceTabPane.getTabs();
                            sourceTabs.remove(draggedTab);

                            ObservableList<Tab> myTabs = myTabPane.getTabs();
                            myTabs.add(draggedTab);

                            myTabPane.getSelectionModel().select(draggedTab);

                            sourceTabPane.checkEmptyAndClose();
                        }

                        getSupport().removeDraggedTab();
                        getSupport().removeSourceTabPane();
                    }

                    event.setDropCompleted(true);
                    event.consume();
                });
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

        // now find the new index
        ObservableList<Node> nodes = headersRegion.getChildren();
        for (Node node : nodes) {

            // get the bounds of the current node
            Bounds bounds = node.getBoundsInParent();
            double midX = bounds.getMinX() + bounds.getWidth() / 2.0;

            // if the mouse is past the tab's horizontal midpoint, the insertion index moves past it
            if (mouseX > midX) {
                index++;
            }
        }

        return index;
    }


    /**
     * Sets the opacity of the header of the actively tragged tab, which must be in the current
     * source TabPane.
     *
     * @param opacity The opacity to set.
     */
    private void setTraggedTabOpacity(double opacity)
    {

        Tab tab = getSupport().getDraggedTab();
        if (tab == null)
            return;

        Pane headersRegion = getHeaderRegionForTabPane(getSupport().getSourceTabPane());
        if (headersRegion == null)
            return;

        for (Node header : headersRegion.getChildrenUnmodifiable()) {
            Tab associatedTab = getTabForHeader(header);
            if (associatedTab == tab) {
                header.setOpacity(opacity);
                break;
            }
        }
    }


    /**
     * Converts a JavaFX Color to a web color string.
     *
     * @param color The JavaFX Color to convert.
     * @return The web color string.
     */
    private String toWebColor(javafx.scene.paint.Color color)
    {
        int red = (int) Math.round(color.getRed() * 255);
        int green = (int) Math.round(color.getGreen() * 255);
        int blue = (int) Math.round(color.getBlue() * 255);
        return String.format("#%02X%02X%02X", red, green, blue);
    }


    /**
     * Highlights the left border of a given header.
     *
     * @param header The header to highlight.
     */
    private void highlightHeader(Node header)
    {

        // save the old style
        if (header.getProperties().get("oldStyle") == null) {
            header.getProperties().put("oldStyle", header.getStyle());
        }

        header.setStyle(highlightStyle());
    }


    /** The inline style of a highlighted header: a left border in the drag color. */
    private String highlightStyle()
    {
        Color col = ((TabletPane) this.getSkinnable()).getDragColor();
        String cssColor = toWebColor(col);

        return "-fx-border-color: transparent transparent transparent "
                + cssColor
                + "; -fx-border-width: 0 0 0 2px;";
    }


    /** Whether {@code header} still carries the highlight — a reset of any skin restores its old style. */
    private boolean isHighlighted(Node header)
    {
        return highlightStyle().equals(header.getStyle());
    }


    /**
     * Resets the style of a given header to the previous style.
     *
     * @param header The header to reset the style for.
     */
    private void resetHeaderStyle(Node header)
    {
        Object old = header.getProperties().get("oldStyle");
        if (old instanceof String) {
            header.setStyle((String) old);
            header.getProperties().remove("oldStyle");
        } else {
            header.setStyle(null); // if nothing was saved, reset inline style
        }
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
     * Returns the headers area as Pane of a given TabPane. The HeadereArea contains the region with
     * the headers of the TabPane and is responsible for painting all tabs.
     *
     * @param tabPane The TabPane to get the headersPane from.
     * @return The Pane containing the headers of the TabPane.
     * @exception Exception If an error occurs during the Reflection.
     * @see TabPane
     * @see TabPaneSkin
     */
    private Pane getHeaderAreaForTabPane(TabPane tabPane)
    {
        // Search ONLY the tab pane's DIRECT children (the skin's own nodes). A subtree lookup()
        // descends into the SELECTED tab's content — e.g. the script editor's own nested tab
        // bars — and returns THEIR header area instead of this pane's, which misplaced the "+"
        // menu and made getHeaderForTab miss (the nested region has a different child count).
        for (Node child : tabPane.getChildrenUnmodifiable())
            if (child instanceof Pane pane && pane.getStyleClass().contains("tab-header-area"))
                return pane;

        log.error(
                "Could not find the tab-header-area in the TabPane. This may cause issues with the TabletPaneSkin.");
        return null;
    }


    /**
     * Returns the Headers Region of a given TabPane. The headersRegion is the parent of all headers
     * in the TabPane. The headers are the draggable areas of the tabs in the TabPane.
     *
     * @param tabPane The TabPane to get the headersRegion from.
     * @return The headersRegion of the TabPane.
     * @exception Exception If an error occurs during the Reflection.
     * @see TabPane
     * @see TabPaneSkin
     */
    private Pane getHeaderRegionForTabPane(TabPane tabPane)
    {
        Pane result = null;
        Pane tabHeaderArea = getHeaderAreaForTabPane(tabPane);

        if (tabHeaderArea == null)
            return null;
        result = (Pane) tabHeaderArea.lookup(".tab-header-area .headers-region");
        if (result == null) {
            log.error(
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

        TabPane tabPane = getSkinnable(); // hier holen wir uns die TabPane
        Pane headersRegion = getHeaderRegionForTabPane(tabPane);
        if (headersRegion == null)
            return null;

        int idx = headersRegion.getChildren().indexOf(header);
        ObservableList<Tab> tabs = tabPane.getTabs();
        return (idx >= 0 && idx < tabs.size()) ? tabs.get(idx) : null;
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

        // finde Index des Tabs …
        int idx = tabPane.getTabs().indexOf(tab);

        // … und gib das entsprechende Header-Node zurück
        return (idx >= 0 && idx < headersRegion.getChildren().size())
                ? headersRegion.getChildren().get(idx)
                : null;
    }
}
