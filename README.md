# TabletFX

[![Maven Central](https://img.shields.io/maven-central/v/info.brusdeylins/tabletfx)](https://central.sonatype.com/artifact/info.brusdeylins/tabletfx)

**Your JavaFX application, on every screen you own, and exactly where you left it.**

TabletFX is a window, tab and display-setup framework for JavaFX desktop applications. Each tab hosts a
self-contained mini application, a *Tablet*, with its own lifecycle and its own configuration. The name is
*tab* + *applet*, in the line of applet and servlet: a small application that lives in a tab. TabletFX has
nothing to do with tablet devices; it is made for desktops with keyboard, mouse and monitors.

TabletFX handles the parts that usually take months to get right: tabs that become windows, layouts that adapt to
the monitors currently connected, and configuration that survives restarts, crashes and docking stations.

![A trading workstation built on TabletFX: every tab is a Tablet, the ⊕ tab opens new ones](docs/img/tabs.png)

TabletFX was extracted from a JavaFX trading workstation that runs charts, order books and portfolios
across a laptop panel, a 49" ultrawide and further monitors for days without a restart.

## Why TabletFX

Professional desktop users do not work in one window. Traders, analysts, engineers and operators spread their
work over several monitors, rearrange it during the day, and expect to find it the same way the next morning.
They also unplug the laptop and work on the train. A stock JavaFX `TabPane` supports none of this. TabletFX
adds it in one dependency.

### Multi-monitor support

-   **One layout per monitor setup.** TabletFX identifies each monitor arrangement by the position and
    resolution of every connected screen. The laptop alone, the laptop docked to an ultrawide, and the
    three-monitor desk each keep their own layout.
-   **Live switching.** When you plug in or unplug a monitor, the running application rearranges itself.
    Windows of the new setup reopen in their saved places. Tablets that have no place in the new setup move to
    the main window, so nothing is lost off-screen.
-   **Safe during the OS reshuffle.** While the operating system moves windows around after a monitor change,
    TabletFX freezes persistence. The reshuffle cannot overwrite the layout you arranged.
-   **Correct window placement.** Normal bounds are stored apart from the maximized and fullscreen state, so
    leaving fullscreen brings back the size you chose. The macOS "zoomed but resized" quirk (JDK-8089765) is
    handled. Fullscreen and maximized windows survive a restart, also when you quit with Cmd+Q.

### Tabs that become windows

![Two windows, each with its own tabs: charts in the main window, the script editor and help in a second one](docs/img/two-windows.png)

-   **Drag and drop everywhere.** Reorder tabs, drag a tab out of the window to open it in a new window, and
    drag it back or into any other window of the application.
-   **Plus tab.** A `+` tab opens a menu of the tablet types you register, so users open new tablets
    where they need them. Register a type with an availability, and the menu greys it out while the resources it
    needs are used up.

![The plus tab's menu: one entry per tablet type, a greyed-out one is not available right now](docs/img/plus-menu.png)

-   **Overflow menu.** When there are more tabs than fit, a menu lists all of them.
-   **Tidy windows.** A secondary window closes by itself when its last tab leaves.

### Configuration support

-   **Three scopes for each tablet.** `INSTANCE` stores values for this one tab. `DISPLAY` stores values for
    this tab in this window on this monitor setup, for example the width of a side bar. `CLASS` stores values
    shared by all tablets of one type. In `INSTANCE`, the keys `title` and `app-type` belong to the framework.
-   **Configuration follows the tab.** Moving a tab to another window takes its configuration along. Closing a
    tab removes it; `closeTablet` closes a tablet from code the same way.
-   **Any setting can depend on the monitor setup.** A value stored in the `DISPLAY` scope exists once per
    monitor setup, for example a zoom level, a font size or column widths. When the setup changes,
    `onDisplayChange` tells the tablet to apply the values of the new setup.
-   **Ready-made helpers for split panes.** `SplitLayout` keeps the layout of a `SplitPane` in the `DISPLAY`
    scope: the divider positions, or the pixel size of a side bar within its minimum and maximum, while the other
    area keeps its own minimum. The arrangement either stays fixed, for example a side bar always on the right, or
    follows the shape of the window: side by side in a wide window, stacked in a tall or narrow one. Sizes are kept
    per arrangement, so switching back restores the earlier size, and a new tab starts with the last size of its
    tablet type. Each instance has its own key, so a tablet can keep as many split panes as it has. A drag is
    written once after a quiet period, not once per mouse move. Install the layout once the split has all its
    items: the divider positions belong to that number of items.

    ```java
    layout = SplitLayout.forDisplay(this, "help.sidebar", split)
            .side(tree, SplitLayout.Side.START, 200, 450, 300)   // min, max, default in px
            .stackBelowAspect(1.2)                               // stacked below width/height 1.2
            .install();
    // in onDisplayChange():
    layout.apply();
    ```

![A chart tablet with two side bars: contract search on the left, order book on the right](docs/img/sidebars.png)

-   **Crash-safe storage.** The default `FileConfigStore` writes atomically through a temporary file. Saves can
    be batched, and a batch still held back at JVM exit is written by a shutdown hook. A file that cannot be read
    is copied aside, never overwritten.
-   **Missing tablet types lose nothing.** A saved tab whose type is not registered in this start, for example
    because a plugin is missing, is left out but keeps its configuration. It is back once the type is.
-   **Pluggable storage.** Implement `ConfigStore` to keep the configuration in a database, on a server or in
    memory for tests. A store deals in strings; the integer and boolean values are built on them.

### Lifecycle hooks

-   **`onInit` and `onDeinit`** wrap the life of each tablet.
-   **`onDisplayChange`** tells a tablet that the monitor setup changed, so it can apply its layout for the new
    setup.
-   **`onTabShownChanged`** reports when a tab is hidden or its window is minimized, so heavy views such as
    canvases can release their GPU memory and rebuild on return.
-   **Fault isolation.** If a tablet fails to build its UI, its tab shows an error message. An error in a later
    hook is logged. The window and all other tablets keep working.
-   **Ask before quitting.** Consume the close request of the primary window and no tablet is closed. Once the
    user agrees, `prepareExit` saves every window, closes the tablets and reports when the toolkit can exit.
    Hiding the primary window closes everything for good, so to put it away, minimize it.
-   **Fast startup.** The saved layout is restored after the main window is shown, not before it.

## Quick start

A tablet extends `AbstractTablet`:

```java
public class HelloTablet extends AbstractTablet
{
    @Override
    public void createUI(Tab tab)
    {
        int opened = getIntProperty(Scope.CLASS, "opened", 0) + 1;
        setIntProperty(Scope.CLASS, "opened", opened);
        tab.setContent(new Label("Hello tablet #" + opened));
    }
}
```

`onInit`, `onDeinit`, `onDisplayChange` and `onTabShownChanged` do nothing until you override them.

A `TabletRegistry` creates tablets by type: register each type with its constructor and its icon. The host
builds the `TabletPane` from a `TabletEnvironment`:

```java
TabletRegistry registry = new TabletRegistry();
registry.register("hello", HelloTablet::new, () -> null); // type, constructor, icon (null for none)

ConfigStore store = new FileConfigStore(Path.of(System.getProperty("user.home"), ".myapp"));
TabletPane tabs = new TabletPane(TabletEnvironment.builder(store, registry)
        .windowTitle("My App")
        .plusMenu(PlusMenuEntry.of("hello", "Hello"))   // type, title
        .build());

stage.setScene(new Scene(tabs));
stage.show();                                       // 800 x 600 on the first start, then as the user left it
```

The icon is any JavaFX `Node`: an image, a shape or a glyph of an icon library your application brings, such as
[Ikonli](https://kordamp.org/ikonli/). It is created anew for each tab and menu entry:

```java
registry.register("hello", HelloTablet::new, () -> new ImageView(helloImage));
registry.register("chart", ChartTablet::new, () -> new FontIcon("mdi2c-chart-line"));   // with Ikonli
```

The plus tab looks like a button in the text color of the tabs; restyle it through its style class `plus-tab`.

On the first show, the `TabletPane` restores the saved windows and tabs for the current monitor setup.
`tabs.openTablet("hello", "Hello")` opens a tablet from code. The builder also takes the drag shadow color, a
startup observer, the scene fill of secondary windows and the language of the framework texts.

## Requirements

-   Java 24 and JavaFX 24 (`javafx.controls`, `javafx.fxml`)
-   No further library

TabletFX is on [Maven Central](https://central.sonatype.com/artifact/info.brusdeylins/tabletfx). JavaFX is not a
dependency of the published artifact: the application brings its own JavaFX for its platform.

```groovy
dependencies {
    implementation 'info.brusdeylins:tabletfx:0.9.0'
    testImplementation testFixtures('info.brusdeylins:tabletfx:0.9.0')   // optional: test helpers
}
```

```xml
<dependency>
    <groupId>info.brusdeylins</groupId>
    <artifactId>tabletfx</artifactId>
    <version>0.9.0</version>
</dependency>
```

### Logging

TabletFX logs through `System.Logger` of the JDK: without further setup to the console, or into the logging of your
application with a bridge on its class path, such as `org.apache.logging.log4j:log4j-jpl` for Log4j or
`org.slf4j:slf4j-jdk-platform-logging` for SLF4J.

## License

Apache License 2.0, see [LICENSE.txt](LICENSE.txt).
Copyright (c) 2023-2026 Matthias Brusdeylins.
