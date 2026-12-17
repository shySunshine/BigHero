package com.bighero.android.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewPoolUrlTest {

  @Test
  fun isLoginPageUrl_matchesWanyiwanLoginRoutesAndThirdPartyAuthHosts() {
    assertTrue(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/login"))
    assertTrue(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/login/xxyx2060170000354938"))
    assertTrue(WebViewPool.isLoginPageUrl("https://wanyiwan.top/login/xxyx2060170000354938?from=1"))
    assertTrue(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/autoLogin"))
    assertTrue(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/autoLogin/callback"))
    assertTrue(WebViewPool.isLoginPageUrl("https://auth.alipay.com/login/index.htm"))
    assertTrue(WebViewPool.isLoginPageUrl("https://passport.4399.com/login"))
    assertTrue(WebViewPool.isLoginPageUrl("https://oauth.example.com/authorize"))

    assertFalse(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/game/xxyx2060170000354938"))
    assertFalse(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/"))
    assertFalse(WebViewPool.isLoginPageUrl("https://www.wanyiwan.top/home"))
    assertFalse(WebViewPool.isLoginPageUrl("http://127.0.0.1:8080/"))
    assertFalse(WebViewPool.isLoginPageUrl("about:blank"))
    assertFalse(WebViewPool.isLoginPageUrl(null))
  }

  @Test
  fun isWanyiwanGamePageUrl_excludesLoginAndHomeRoutes() {
    assertTrue(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/game/xxyx2060170000354938"))
    assertTrue(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/web/?type=paladinx"))
    assertTrue(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/"))

    assertFalse(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/login/xxyx2060170000354938"))
    assertFalse(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/autoLogin"))
    assertFalse(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/home"))
    assertFalse(WebViewPool.isWanyiwanGamePageUrl("https://www.wanyiwan.top/portal"))
    assertFalse(WebViewPool.isWanyiwanGamePageUrl("https://auth.alipay.com/login/index.htm"))
    assertFalse(WebViewPool.isWanyiwanGamePageUrl("http://127.0.0.1:8080/"))
  }
}
