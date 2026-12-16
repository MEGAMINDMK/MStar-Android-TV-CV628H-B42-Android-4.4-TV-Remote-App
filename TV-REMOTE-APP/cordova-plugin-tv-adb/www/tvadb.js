var exec = require('cordova/exec');

var TvAdb = {

    /** Send a raw shell command to the TV. */
    shell: function (host, port, command, success, error) {
        exec(success || function () {}, error || function () {},
             'TvAdb', 'shell', [host, port, command]);
    },

    /** Send a single keycode. */
    sendKey: function (host, port, keycode, success, error) {
        TvAdb.shell(host, port, 'input keyevent ' + keycode, success, error);
    },

    /** Send several keycodes in one shell call. */
    sendKeys: function (host, port, keycodes, success, error) {
        var cmd = keycodes.map(function (k) { return 'input keyevent ' + k; }).join('; ');
        TvAdb.shell(host, port, cmd, success, error);
    },

    /** Type text into whatever text field is focused on the TV. */
    sendText: function (host, port, text, success, error) {
        var safe = String(text).replace(/'/g, "'\\''");
        TvAdb.shell(host, port, "input text '" + safe + "'", success, error);
    },

    /** Open a URL on the TV. */
    openUrl: function (host, port, url, success, error) {
        var safe = String(url).replace(/'/g, "'\\''");
        TvAdb.shell(host, port,
            "am start -a android.intent.action.VIEW -d '" + safe + "'",
            success, error);
    },

    volumeUp:   function (h, p, ok, err) { TvAdb.sendKey(h, p, 24,  ok, err); },
    volumeDown: function (h, p, ok, err) { TvAdb.sendKey(h, p, 25,  ok, err); },
    mute:       function (h, p, ok, err) { TvAdb.sendKey(h, p, 164, ok, err); },

    up:    function (h, p, ok, err) { TvAdb.sendKey(h, p, 19, ok, err); },
    down:  function (h, p, ok, err) { TvAdb.sendKey(h, p, 20, ok, err); },
    left:  function (h, p, ok, err) { TvAdb.sendKey(h, p, 21, ok, err); },
    right: function (h, p, ok, err) { TvAdb.sendKey(h, p, 22, ok, err); },
    ok:    function (h, p, ok, err) { TvAdb.sendKey(h, p, 23, ok, err); },
    back:  function (h, p, ok, err) { TvAdb.sendKey(h, p, 4,  ok, err); },
    home:  function (h, p, ok, err) { TvAdb.sendKey(h, p, 3,  ok, err); },
    menu:  function (h, p, ok, err) { TvAdb.sendKey(h, p, 82, ok, err); },
    play:  function (h, p, ok, err) { TvAdb.sendKey(h, p, 85, ok, err); },

    closeAll: function (host, port, success, error) {
        TvAdb.shell(host, port,
            'input keyevent 4; input keyevent 4; input keyevent 3; am kill-all',
            success, error);
    }
};

module.exports = TvAdb;