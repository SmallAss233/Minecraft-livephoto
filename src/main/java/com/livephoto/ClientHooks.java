package com.livephoto;

/**
 * 公共端和客户端之间的「插座」。
 *
 * 因为工程把源码分成了 main（两边都跑）和 client（只有客户端）两部分，
 * main 里的代码**不能**直接引用 client 里的类，否则服务端一加载就崩。
 * 所以这里放一个空壳接口，客户端启动时把自己的实现塞进来。
 */
public final class ClientHooks {
	/** 按下快门时要干的事。默认什么都不做（服务端就是这个状态）。 */
	public interface Shutter {
		void shoot();
	}

	public static volatile Shutter shutter = () -> { };

	/** 蹲下右键相机时打开设置界面（只有客户端会塞实现） */
	public static volatile Runnable settings = () -> { };

	private ClientHooks() {
	}
}
