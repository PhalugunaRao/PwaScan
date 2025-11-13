package com.ekincare.ui

import androidx.appcompat.app.AlertDialog
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.ekincare.R

class ReusableAlertDialog  constructor(context: Context) : AlertDialog(context) {

    private var tvTitle: TextView? = null
    private var tvDesc: TextView? = null
    lateinit var  btnLeft: Button
    lateinit var  btnRight: Button
    lateinit var  btnMiddle: Button
    private var layoutTwoButtons: LinearLayout? = null
    private var layoutOneButton: LinearLayout? = null
    private val isInfoMode = false
    private var alertIcon: ImageView? = null
    private var dialogActionListener: DialogActionListener? = null
    private var descriptionAlignment : Int = Gravity.START

    private val mOnClickListener = View.OnClickListener { v -> dialogActionListener!!.onAction(v) }

    init {
        initialize()
    }

    private fun initialize() {
        val view = LayoutInflater.from(context).inflate(R.layout.my_alert_layout, null)
        tvTitle = view.findViewById(R.id.tv_title)
        tvDesc = view.findViewById(R.id.tv_desc)
        alertIcon = view.findViewById(R.id.alert_icon)

        btnLeft = view.findViewById(R.id.btn_left)
        btnRight = view.findViewById(R.id.btn_right)
        btnMiddle = view.findViewById(R.id.btn_middle)

        layoutOneButton = view.findViewById(R.id.layout_one_button)
        layoutTwoButtons = view.findViewById(R.id.layout_two_button)

        setClickListener(btnLeft, btnRight, btnMiddle)
        setView(view)
    }



    private fun setClickListener(vararg views: View) {
        for (view in views) {
            view.setOnClickListener(mOnClickListener)
        }
    }

    fun setOnActionListener(dialogActionListener: DialogActionListener) {
        this.dialogActionListener = dialogActionListener
    }

    fun setAlertTitle(title: String?)  {
        if (title != null) {
            tvTitle!!.visibility = View.VISIBLE
            tvTitle!!.text = title
        }
    }

    fun setTitleTextAppearance(style : Int) {
        tvTitle?.setTextAppearance(style)
    }

    fun setAlertDesciption(desciption: String) {
        tvDesc!!.visibility = View.VISIBLE
        tvDesc!!.text = desciption
    }

    fun setRightButtonText(text: String) {
        layoutTwoButtons!!.visibility = View.VISIBLE
        layoutOneButton!!.visibility = View.GONE
        btnRight!!.visibility = View.VISIBLE
        btnRight!!.text = text
    }

    fun setLeftButtonText(text: String) {
        layoutTwoButtons!!.visibility = View.VISIBLE
        layoutOneButton!!.visibility = View.GONE
        btnLeft!!.visibility = View.VISIBLE
        btnLeft!!.text = text
    }

    fun singleButton(text: String) {
        layoutTwoButtons!!.visibility = View.VISIBLE
        layoutOneButton!!.visibility = View.GONE
        btnLeft!!.visibility = View.GONE
        btnRight!!.text = text
    }

    fun setMiddleButtonText(text: String) {
        layoutTwoButtons!!.visibility = View.GONE
        layoutOneButton!!.visibility = View.VISIBLE
        btnMiddle!!.text = text
    }

    fun setAlertIcon(drawable: Drawable) {
        alertIcon!!.visibility = View.VISIBLE
        alertIcon!!.background = drawable
    }

    fun setDescriptionAlignment(alignment : Int) {
        tvDesc?.gravity = alignment
    }



    interface DialogActionListener {
        fun onAction(viewId: View)
    }

}
