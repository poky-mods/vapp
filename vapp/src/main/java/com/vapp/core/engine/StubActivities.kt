package com.vapp.core.engine

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.vapp.core.ams.ActivitySlot
import com.vapp.core.ams.StubIntentFactory
import com.vapp.core.ams.VActivityManagerService
import com.vapp.core.policy.StubVariant

/**
 * The host-side component that gets a guest activity launched.
 *
 * A stub is almost never the activity the user sees. Its only job is to be a
 * *declared* host component, so `ActivityTaskManager` accepts the launch. Once
 * the guest is loaded, the stub re-launches itself; on that second attempt
 * [ActivityThreadHook] rewrites the pending launch record to the guest activity,
 * and the framework instantiates the guest class instead. The stub then finishes.
 *
 * That indirection is deliberate and is what makes the guest a first-class
 * activity: it owns its window, its task entry and its whole lifecycle, because
 * the framework launched it exactly as it launches any installed app.
 *
 * A stub that is still on screen past the retry is a genuine failure, and it
 * says so instead of showing an empty window.
 */
abstract class BaseStubActivity : Activity() {

    private companion object {
        const val TAG = "VApp.Stub"
    }

    private var slot: ActivitySlot? = null
    private var trampoline = false

    /** The stub variant this concrete class implements. */
    protected abstract val variant: StubVariant

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The intent the framework delivered is our own stub intent, so it holds
        // the slot index. No index means a stale task resurrected after the
        // process died: close it rather than let it block a new launch.
        val slotIndex = StubIntentFactory.slotIndex(intent)
        val reserved = slotIndex?.let { VActivityManagerService.slotAt(it) }
        if (reserved == null) {
            Log.w(TAG, "${javaClass.simpleName} has no reserved slot, closing")
            finishAndRemoveTask()
            return
        }

        slot = reserved
        VClient.attach(VClient.Identity(reserved.packageName, reserved.userId, reserved.packageName))

        val runtime = Engine.runtimeForSlot(reserved)
        if (runtime == null) {
            showFailure(reserved, null, "guest runtime could not be created")
            return
        }

        // Boot the guest, then relaunch so the unwrapper can rewrite the record.
        if (relaunchForUnwrap(reserved, runtime.classLoader)) {
            trampoline = true
            finish()
            return
        }

        // Either the retry already happened or there is nothing to unwrap: this
        // is a real failure, not a normal step.
        showFailure(reserved, runtime, "activity launch was not unwrapped")
    }

    override fun onResume() {
        super.onResume()
        Engine.onStubActivityResume(this)
    }

    override fun onDestroy() {
        // A trampoline keeps its slot: the guest activity that replaces it still
        // needs the mapping. The guest's own destroy releases it.
        if (!trampoline) slot?.let { VActivityManagerService.release(it.stubIndex) }
        VClient.detach()
        super.onDestroy()
    }

    /**
     * Re-launch the same target through this stub, flagged so it happens once.
     *
     * Failure to start is not fatal: the caller falls through to the failure view.
     */
    private fun relaunchForUnwrap(reserved: ActivitySlot, loader: ClassLoader): Boolean {
        if (intent.getBooleanExtra(StubIntentFactory.EXTRA_TRAMPOLINE_ATTEMPTED, false)) return false

        val target = StubIntentFactory.targetIntent(intent, loader) ?: return false
        val info = StubIntentFactory.targetInfo(intent, loader) ?: return false

        val next = StubIntentFactory.build(this, reserved, target, info, variant).apply {
            putExtra(StubIntentFactory.EXTRA_TRAMPOLINE_ATTEMPTED, true)
        }

        return runCatching {
            startActivity(next)
            true
        }.onFailure {
            Log.w(TAG, "trampoline relaunch failed for ${reserved.packageName}", it)
        }.getOrDefault(false)
    }

    /**
     * Shown when the guest could not take over. It reports the facts (slot,
     * target, why) rather than pretending to be the guest's UI — a wrong mapping
     * should look wrong.
     */
    private fun showFailure(reserved: ActivitySlot, runtime: GuestRuntime?, reason: String) {
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(48, 48, 48, 48)
                addView(line(reserved.packageName, 19f, Color.DKGRAY, bold = true))
                addView(line("user ${reserved.userId} · slot ${reserved.stubIndex}", 13f, Color.GRAY))
                reserved.guestActivity?.let { addView(line(it, 12f, Color.GRAY)) }
                addView(line(reason, 13f, Color.rgb(0xB0, 0x30, 0x30)))
                if (runtime != null) {
                    addView(line("framework-backed ${runtime.isFrameworkBacked}", 11f, Color.GRAY))
                    addView(line("application ${runtime.application?.javaClass?.name ?: "none"}", 11f, Color.GRAY))
                }
            },
        )
    }

    private fun line(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
}

// One class per slot and stub variant (:vp0 … :vp3). The count and the variant
// set are asserted by tools/check_project.py against the manifest, so a pool
// change cannot silently desynchronise the two.

class StubActivityP0 : BaseStubActivity() {
    override val variant = StubVariant.DEFAULT
}
class StubActivityP0SingleTop : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TOP
}
class StubActivityP0SingleTask : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TASK
}
class StubActivityP0Portrait : BaseStubActivity() {
    override val variant = StubVariant.PORTRAIT
}
class StubActivityP0Landscape : BaseStubActivity() {
    override val variant = StubVariant.LANDSCAPE
}

class StubActivityP1 : BaseStubActivity() {
    override val variant = StubVariant.DEFAULT
}
class StubActivityP1SingleTop : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TOP
}
class StubActivityP1SingleTask : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TASK
}
class StubActivityP1Portrait : BaseStubActivity() {
    override val variant = StubVariant.PORTRAIT
}
class StubActivityP1Landscape : BaseStubActivity() {
    override val variant = StubVariant.LANDSCAPE
}

class StubActivityP2 : BaseStubActivity() {
    override val variant = StubVariant.DEFAULT
}
class StubActivityP2SingleTop : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TOP
}
class StubActivityP2SingleTask : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TASK
}
class StubActivityP2Portrait : BaseStubActivity() {
    override val variant = StubVariant.PORTRAIT
}
class StubActivityP2Landscape : BaseStubActivity() {
    override val variant = StubVariant.LANDSCAPE
}

class StubActivityP3 : BaseStubActivity() {
    override val variant = StubVariant.DEFAULT
}
class StubActivityP3SingleTop : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TOP
}
class StubActivityP3SingleTask : BaseStubActivity() {
    override val variant = StubVariant.SINGLE_TASK
}
class StubActivityP3Portrait : BaseStubActivity() {
    override val variant = StubVariant.PORTRAIT
}
class StubActivityP3Landscape : BaseStubActivity() {
    override val variant = StubVariant.LANDSCAPE
}
