// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.util.LinkedHashMap;
import java.util.Map;

/** The lines "key=value" of CAPS, SETTINGS and REPORT (docs/PROTOCOL.md). No Android calls: testable on a PC. */
final class Text {
    private Text() {
    }

    static Map<String, String> read(String text) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : text == null ? new String[0] : text.split("\n")) {
            int is = line.indexOf('=');
            if (is > 0) {
                values.put(line.substring(0, is).trim(), line.substring(is + 1).trim());
            }
        }
        return values;
    }

    static int number(String text, int otherwise) {
        try {
            return text == null ? otherwise : Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }
}
