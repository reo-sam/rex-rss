package io.github.reosam.rex.ios

import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIStatusBarStyle
import platform.UIKit.UIStatusBarStyleDarkContent
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController

/**
 * Holds the Compose screen and sets the status bar's text dark or light to suit the colours the app
 * draws ([io.github.reosam.rex.ui.SystemBarsEffect]), as Android does, whatever the system's own mode.
 */
internal class RexHostController(private val content: UIViewController) : UIViewController(nibName = null, bundle = null) {
    var darkStatusBar: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            setNeedsStatusBarAppearanceUpdate()
        }

    @OptIn(ExperimentalForeignApi::class)
    override fun viewDidLoad() {
        super.viewDidLoad()
        currentHost = this
        addChildViewController(content)
        content.view.setFrame(view.bounds)
        content.view.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        view.addSubview(content.view)
        content.didMoveToParentViewController(this)
    }

    override fun preferredStatusBarStyle(): UIStatusBarStyle =
        if (darkStatusBar) UIStatusBarStyleDarkContent else UIStatusBarStyleLightContent
}

/** The app's screen once it has loaded; there is one window. */
internal var currentHost: RexHostController? = null
    private set
