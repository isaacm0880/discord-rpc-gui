#include <gio/gio.h>
#include <glib-unix.h>
#include <stdio.h>
#include <unistd.h>

static const char watcher[] = "org.kde.StatusNotifierWatcher";
static const char object_path[] = "/StatusNotifierItem";
static const char menu_path[] = "/Menu";
static const char *labels[] = {"", "Show Discord RPC GUI", "Connect", "Toggle close to tray", "Quit"};
static const char *actions[] = {"", "show", "connection", "toggle", "quit"};
static GVariant *icon;
static gboolean connection_active;
static guint revision = 1;

typedef struct {
    GMainLoop *loop;
    GDBusConnection *bus;
} TrayContext;

static const char xml[] =
    "<node><interface name='org.kde.StatusNotifierItem'>"
    "<property name='Category' type='s' access='read'/>"
    "<property name='Id' type='s' access='read'/>"
    "<property name='Title' type='s' access='read'/>"
    "<property name='Status' type='s' access='read'/>"
    "<property name='IconName' type='s' access='read'/>"
    "<property name='IconPixmap' type='a(iiay)' access='read'/>"
    "<property name='ToolTip' type='(sa(iiay)ss)' access='read'/>"
    "<property name='ItemIsMenu' type='b' access='read'/>"
    "<property name='Menu' type='o' access='read'/>"
    "<method name='Activate'><arg type='i'/><arg type='i'/></method>"
    "<method name='SecondaryActivate'><arg type='i'/><arg type='i'/></method>"
    "<method name='ContextMenu'><arg type='i'/><arg type='i'/></method>"
    "</interface><interface name='com.canonical.dbusmenu'>"
    "<property name='Version' type='u' access='read'/>"
    "<property name='TextDirection' type='s' access='read'/>"
    "<property name='Status' type='s' access='read'/>"
    "<property name='IconThemePath' type='as' access='read'/>"
    "<signal name='LayoutUpdated'><arg type='u'/><arg type='i'/></signal>"
    "<method name='GetLayout'><arg type='i'/><arg type='i'/><arg type='as'/>"
    "<arg type='u' direction='out'/><arg type='(ia{sv}av)' direction='out'/></method>"
    "<method name='GetGroupProperties'><arg type='ai'/><arg type='as'/>"
    "<arg type='a(ia{sv})' direction='out'/></method>"
    "<method name='Event'><arg type='i'/><arg type='s'/><arg type='v'/><arg type='u'/></method>"
    "<method name='EventGroup'><arg type='a(isvu)'/><arg type='ai' direction='out'/></method>"
    "<method name='AboutToShow'><arg type='i'/><arg type='b' direction='out'/></method>"
    "</interface></node>";

static void send_action(const char *action) {
    puts(action);
    fflush(stdout);
}

static gboolean valid_item(int id) {
    return id > 0 && id < (int)G_N_ELEMENTS(labels);
}

static GVariant *item_properties(int id) {
    GVariantBuilder props;
    g_variant_builder_init(&props, G_VARIANT_TYPE_VARDICT);
    if (valid_item(id)) {
        g_variant_builder_add(&props, "{sv}", "label", g_variant_new_string(id == 2 && connection_active ? "Disconnect" : labels[id]));
    } else if (id == 0) {
        g_variant_builder_add(&props, "{sv}", "children-display", g_variant_new_string("submenu"));
    }
    return g_variant_builder_end(&props);
}

static GVariant *item_layout(int id, int depth) {
    GVariantBuilder children;
    g_variant_builder_init(&children, G_VARIANT_TYPE("av"));
    if (id == 0 && depth != 0) {
        for (int child = 1; valid_item(child); ++child) {
            g_variant_builder_add(&children, "v", item_layout(child, 0));
        }
    }
    return g_variant_new("(i@a{sv}@av)", id, item_properties(id), g_variant_builder_end(&children));
}

static void menu_event(GVariant *event) {
    int id;
    const char *name;
    g_variant_get_child(event, 0, "i", &id);
    g_variant_get_child(event, 1, "&s", &name);
    if (valid_item(id) && g_str_equal(name, "clicked")) send_action(actions[id]);
}

static void method_call(GDBusConnection *bus, const char *sender, const char *path,
                        const char *interface, const char *method, GVariant *args,
                        GDBusMethodInvocation *invocation, gpointer data) {
    GVariant *result = NULL;
    if (g_str_equal(interface, "org.kde.StatusNotifierItem")) {
        if (!g_str_equal(method, "ContextMenu")) send_action("show");
    } else if (g_str_equal(method, "GetLayout")) {
        int id, depth;
        g_variant_get_child(args, 0, "i", &id);
        g_variant_get_child(args, 1, "i", &depth);
        result = g_variant_new("(u@(ia{sv}av))", revision, item_layout(id, depth));
    } else if (g_str_equal(method, "GetGroupProperties")) {
        g_autoptr(GVariant) ids = g_variant_get_child_value(args, 0);
        GVariantBuilder properties;
        g_variant_builder_init(&properties, G_VARIANT_TYPE("a(ia{sv})"));
        for (gsize index = 0; index < g_variant_n_children(ids); ++index) {
            int id;
            g_variant_get_child(ids, index, "i", &id);
            g_variant_builder_add(&properties, "(i@a{sv})", id, item_properties(id));
        }
        result = g_variant_new("(@a(ia{sv}))", g_variant_builder_end(&properties));
    } else if (g_str_equal(method, "Event")) {
        menu_event(args);
    } else if (g_str_equal(method, "EventGroup")) {
        g_autoptr(GVariant) events = g_variant_get_child_value(args, 0);
        for (gsize index = 0; index < g_variant_n_children(events); ++index) {
            g_autoptr(GVariant) event = g_variant_get_child_value(events, index);
            menu_event(event);
        }
        result = g_variant_new("(@ai)", g_variant_new_array(G_VARIANT_TYPE_INT32, NULL, 0));
    } else if (g_str_equal(method, "AboutToShow")) {
        result = g_variant_new("(b)", FALSE);
    }
    g_dbus_method_invocation_return_value(invocation, result);
}

static GVariant *get_property(GDBusConnection *bus, const char *sender, const char *path,
                              const char *interface, const char *name, GError **error, gpointer data) {
    if (g_str_equal(interface, "com.canonical.dbusmenu")) {
        if (g_str_equal(name, "Version")) return g_variant_new_uint32(3);
        if (g_str_equal(name, "TextDirection")) return g_variant_new_string("ltr");
        if (g_str_equal(name, "IconThemePath")) return g_variant_new_strv(NULL, 0);
        return g_variant_new_string("normal");
    }
    if (g_str_equal(name, "Category")) return g_variant_new_string("ApplicationStatus");
    if (g_str_equal(name, "Id")) return g_variant_new_string("discord-rpc-gui");
    if (g_str_equal(name, "Title")) return g_variant_new_string("Discord RPC GUI");
    if (g_str_equal(name, "Status")) return g_variant_new_string("Active");
    if (g_str_equal(name, "IconName")) return g_variant_new_string("");
    if (g_str_equal(name, "IconPixmap")) return g_variant_ref(icon);
    if (g_str_equal(name, "ToolTip")) {
        return g_variant_new("(s@a(iiay)ss)", "", g_variant_ref(icon), "Discord RPC GUI", "Discord Rich Presence");
    }
    if (g_str_equal(name, "ItemIsMenu")) return g_variant_new_boolean(FALSE);
    return g_variant_new_object_path(menu_path);
}

static gboolean handle_parent(gint fd, GIOCondition condition, gpointer data) {
    TrayContext *context = data;
    if (condition & (G_IO_HUP | G_IO_ERR)) {
        g_main_loop_quit(context->loop);
        return G_SOURCE_REMOVE;
    }
    char updates[64];
    ssize_t count = read(fd, updates, sizeof updates);
    if (count <= 0) {
        g_main_loop_quit(context->loop);
        return G_SOURCE_REMOVE;
    }
    gboolean active = updates[count - 1] == '1';
    if (active != connection_active) {
        connection_active = active;
        g_dbus_connection_emit_signal(context->bus, NULL, menu_path, "com.canonical.dbusmenu",
            "LayoutUpdated", g_variant_new("(ui)", ++revision, 0), NULL);
    }
    return G_SOURCE_CONTINUE;
}

static void registered(GObject *source, GAsyncResult *result, gpointer data) {
    g_autoptr(GVariant) reply = g_dbus_connection_call_finish(G_DBUS_CONNECTION(source), result, NULL);
    if (reply) {
        send_action("ready");
    } else {
        g_main_loop_quit(data);
    }
}

int main(int argc, char **argv) {
    g_autoptr(GError) error = NULL;
    g_autofree char *pixels = NULL;
    gsize length;
    if (argc != 2 || !g_file_get_contents(argv[1], &pixels, &length, NULL) || length != 32 * 32 * 4) return 1;
    GVariantBuilder images;
    g_variant_builder_init(&images, G_VARIANT_TYPE("a(iiay)"));
    g_variant_builder_add(&images, "(ii@ay)", 32, 32,
        g_variant_new_fixed_array(G_VARIANT_TYPE_BYTE, pixels, length, 1));
    icon = g_variant_ref_sink(g_variant_builder_end(&images));

    g_autoptr(GDBusConnection) bus = g_bus_get_sync(G_BUS_TYPE_SESSION, NULL, &error);
    if (!bus) return 1;
    g_autoptr(GDBusNodeInfo) info = g_dbus_node_info_new_for_xml(xml, &error);
    if (!info) return 1;
    static const GDBusInterfaceVTable handlers = {.method_call = method_call, .get_property = get_property};
    if (!g_dbus_connection_register_object(bus, object_path, info->interfaces[0], &handlers, NULL, NULL, &error) ||
        !g_dbus_connection_register_object(bus, menu_path, info->interfaces[1], &handlers, NULL, NULL, &error)) return 1;

    g_autoptr(GMainLoop) loop = g_main_loop_new(NULL, FALSE);
    g_dbus_connection_call(bus, watcher, "/StatusNotifierWatcher", watcher, "RegisterStatusNotifierItem",
        g_variant_new("(s)", object_path), NULL, G_DBUS_CALL_FLAGS_NONE, 2500, NULL, registered, loop);
    TrayContext context = {.loop = loop, .bus = bus};
    g_unix_fd_add(STDIN_FILENO, G_IO_IN | G_IO_HUP | G_IO_ERR, handle_parent, &context);
    g_main_loop_run(loop);
    g_variant_unref(icon);
    return 0;
}
