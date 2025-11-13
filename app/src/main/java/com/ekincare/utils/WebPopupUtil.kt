package com.ekincare.utils
import android.content.Intent
import android.provider.Settings
import android.view.View
import com.ekincare.R
import com.ekincare.PwaWebViewActivity
import com.ekincare.ui.ReusableAlertDialog

class WebPopupUtil {
    companion object {
        fun showPopup(activity: PwaWebViewActivity) {
            if (!isDeviceSecure(activity)) {
                val myAlertDialog = ReusableAlertDialog(activity)
                myAlertDialog.setAlertDesciption("No lock detected. To add lock go to settings > Security")
                myAlertDialog.setRightButtonText("OK")
                myAlertDialog.setLeftButtonText("Cancel")
                myAlertDialog.setOnActionListener(object : ReusableAlertDialog.DialogActionListener {
                    override fun onAction(viewId: View) {
                        myAlertDialog.dismiss()
                        when (viewId.id) {
                            R.id.btn_left -> {
                                myAlertDialog.dismiss()
                            }
                            R.id.btn_right -> {
                                myAlertDialog.dismiss()
                                checkMycontext(activity)?.startActivityForResult(Intent(Settings.ACTION_SETTINGS), 0)
                            }
                        }
                    }
                })
                myAlertDialog.show()
            }
        }
    }
}
