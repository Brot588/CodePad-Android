package com.codepad.ide.term

/** 一个能接收终端键盘输入的前台任务（PTY 程序或 Python 桥接） */
interface ConsoleInput {
    fun write(data: ByteArray)
}
