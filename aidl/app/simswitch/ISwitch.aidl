package app.simswitch;

import android.os.Bundle;

interface ISwitch {
    void destroy() = 16777114;
    Bundle status() = 1;
    oneway void run(int op, int a, int b) = 2;
}
