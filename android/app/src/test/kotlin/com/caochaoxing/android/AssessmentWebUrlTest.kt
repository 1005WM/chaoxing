// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (c) 2026 Pybsama.

package com.caochaoxing.android

import com.caochaoxing.android.ui.screens.assessmentItemUrl
import com.caochaoxing.android.ui.screens.desktopAssessmentCourseFallback
import com.caochaoxing.android.ui.screens.desktopAssessmentFallbackUrl
import com.caochaoxing.android.ui.screens.desktopAssessmentUrl
import com.caochaoxing.android.ui.screens.isAllowedAssessmentUrl
import com.caochaoxing.android.ui.screens.isDesktopAssessmentUrl
import com.caochaoxing.android.ui.screens.isIndividualDesktopAssessmentUrl
import com.caochaoxing.android.ui.screens.preferDesktopAssessment
import com.caochaoxing.android.ui.screens.isMobileHomeworkUrl
import com.caochaoxing.android.ui.screens.isMobileExamUrl
import com.caochaoxing.android.ui.screens.isDesktopExamUrl
import com.caochaoxing.android.ui.screens.assessmentMobileUserAgent
import com.caochaoxing.core.model.ChaoxingClientPreset
import com.caochaoxing.core.model.ChaoxingAssessmentItem
import com.caochaoxing.core.model.ChaoxingAssessmentKind
import com.caochaoxing.core.model.ChaoxingCourse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssessmentWebUrlTest {
    @Test
    fun onlyHttpsChaoxingHostsAreAllowed() {
        assertTrue(isAllowedAssessmentUrl("https://mooc1-api.chaoxing.com/work/phone/task-work?workId=1"))
        assertTrue(isAllowedAssessmentUrl("https://mooc1.chaoxing.com/mooc-ans/work/index"))
        assertTrue(isAllowedAssessmentUrl("https://chaoxing.com/"))
    }

    @Test
    fun workItemsMapToDesktopHomeworkPage() {
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "结课作业",
            statusText = "做作业",
            courseId = 300001L,
            classId = 200001,
            taskUrl = "https://mooc1-api.chaoxing.com/work/phone/task-work?courseId=300001&classId=200001&workId=9001",
        )
        assertEquals(
            "https://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew?courseId=300001&classId=200001&workId=9001",
            desktopAssessmentUrl(item),
        )
    }

    @Test
    fun mappingSurvivesChineseTitleAndUppercaseKeys() {
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "任务5-2 分组查询",
            statusText = "做作业",
            courseId = 300001L,
            classId = 200001,
            taskUrl = "https://mooc1-api.chaoxing.com/work/phone/task-work" +
                "?CourseId=300001&ClassId=200001&WorkId=9001&title=任务 5-2 分组查询",
        )
        assertEquals(
            "https://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew?courseId=300001&classId=200001&workId=9001",
            desktopAssessmentUrl(item),
        )
    }

    @Test
    fun missingWorkIdKeepsOriginalAssignmentLink() {
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "作业",
            statusText = "做作业",
            courseId = 300001L,
            classId = 200001,
            taskUrl = "https://mooc1-api.chaoxing.com/work/phone/task-work?courseId=300001&classId=200001",
        )
        assertNull(desktopAssessmentUrl(item, courseCpi = 7001))
        assertEquals(item.taskUrl, assessmentItemUrl(item))
    }

    @Test
    fun missingDesktopWorkPageFallsBackToCourseEntryAsSwitchTarget() {
        val course = ChaoxingCourse(
            courseName = "课程",
            teacherName = "老师",
            courseId = 300001L,
            classId = 200001,
            imageURL = "",
            cpi = 7001L,
        )
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "缺编号的作业",
            statusText = "做作业",
            courseId = 300001L,
            classId = 200001,
            taskUrl = "https://mooc1-api.chaoxing.com/work/phone/task-work?courseId=300001&classId=200001",
        )

        // 单项电脑版映射仍为空，但回退出一个可用的电脑版目标，切换按钮得以保留。
        assertNull(desktopAssessmentUrl(item, course.cpi))
        val fallback = desktopAssessmentFallbackUrl(item, course)
        assertTrue(fallback != null)
        assertTrue(isDesktopAssessmentUrl(fallback!!))
        assertTrue(fallback != item.taskUrl)
        assertTrue(preferDesktopAssessment(fallback, item.taskUrl))
        assertFalse(isIndividualDesktopAssessmentUrl(fallback))
        assertTrue(isMobileHomeworkUrl(item.taskUrl!!))
    }

    @Test
    fun individualDesktopPageKeepsDesktopAsInitialView() {
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "作业",
            statusText = "做作业",
            taskUrl = "https://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew?workId=9&courseId=3&classId=2",
        )
        val desktop = desktopAssessmentUrl(item)
        assertTrue(desktop != null)
        assertTrue(isIndividualDesktopAssessmentUrl(desktop!!))
    }

    @Test
    fun examsHaveDesktopCourseSwitchTargetAndKeepOriginalMobileLink() {
        val exam = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.EXAM,
            title = "考试",
            statusText = "未开始",
            courseId = 3,
            classId = 2,
            taskUrl = "https://mooc1-api.chaoxing.com/exam/phone/task-exam?examId=1",
        )
        val course = ChaoxingCourse("课程", "老师", 3, 2, "")
        val desktop = desktopAssessmentFallbackUrl(exam, course)!!
        assertTrue(isDesktopAssessmentUrl(desktop))
        assertFalse(isIndividualDesktopAssessmentUrl(desktop))
        assertFalse(preferDesktopAssessment(desktop, exam.taskUrl))
        assertTrue(desktop != exam.taskUrl)
        assertEquals("https://mooc1-api.chaoxing.com/exam/phone/task-exam?examId=1", assessmentItemUrl(exam))
    }

    @Test
    fun examEntryKeepsCpiAndDesktopExamLinksAreRecognizedWithoutBecomingHomework() {
        val exam = ChaoxingAssessmentItem(ChaoxingAssessmentKind.EXAM, "考试", statusText = "未参加", courseId = 3, classId = 2,
            taskUrl = "https://mooc1-api.chaoxing.com/exam-ans/exam/phone/task-exam?taskrefId=9&cpi=7&enc=a%2Bb")
        assertTrue(desktopAssessmentFallbackUrl(exam, null)!!.contains("cpi=7"))
        assertTrue(isMobileExamUrl(exam.taskUrl!!))
        for (prefix in listOf("", "/exam-ans", "/mooc-ans")) {
            val desktop = "https://mooc1.chaoxing.com$prefix/exam/test/reVersionTestStartNew?taskrefId=9&enc=a%2Bb"
            assertTrue(isDesktopExamUrl(desktop))
            assertTrue(isDesktopAssessmentUrl(desktop))
            assertFalse(isMobileExamUrl(desktop))
            assertEquals(desktop, desktopAssessmentUrl(exam.copy(taskUrl = desktop)))
            assertFalse(com.caochaoxing.android.ui.screens.isHomeworkDetailUrl(desktop))
        }
        assertFalse(isMobileExamUrl("https://chaoxing.com.evil.com/exam/phone/task-exam"))
    }

    @Test
    fun mobileBrowserUsesConfiguredClientIdentityWithoutDroppingBrowserCapabilities() {
        val browser = "Mozilla/5.0 (Linux; Android 16; wv) AppleWebKit/537.36 Mobile Safari/537.36"
        val agent = assessmentMobileUserAgent(browser, ChaoxingClientPreset.DEFAULT.userAgent)
        assertTrue(agent.startsWith(browser))
        assertTrue(agent.contains("ChaoXingStudy_"))
        assertTrue(agent.contains("android_phone"))
        assertEquals(ChaoxingClientPreset.XUE_ZAI_XI_DIAN.userAgent,
            assessmentMobileUserAgent(browser, ChaoxingClientPreset.XUE_ZAI_XI_DIAN.userAgent))
        assertEquals("Mozilla/5.0 custom-client", assessmentMobileUserAgent(browser, "Mozilla/5.0 custom-client"))
        assertEquals(browser, assessmentMobileUserAgent(browser, " "))
    }

    @Test
    fun courseAndListLinksAreNotIndividualAssignments() {
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "作业",
            statusText = "做作业",
            courseId = 3,
            classId = 2,
        )
        val base = "https://mooc1.chaoxing.com"
        listOf(
            null,
            "$base/visit/stucoursemiddle?courseid=3&clazzid=2",
            "$base/mooc-ans/mycourse/studentstudy?chapterId=9&id=7",
            "$base/mooc-ans/mooc2/work/list?courseId=3&classId=2",
            "$base/phone/moocAnalysis/workList?courseId=3&classId=2",
        ).forEach { url ->
            assertNull(assessmentItemUrl(item.copy(taskUrl = url)))
            assertNull(desktopAssessmentUrl(item.copy(taskUrl = url)))
        }
    }

    @Test
    fun desktopLinksKeepServerParameters() {
        val item = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "作业",
            statusText = "做作业",
            taskUrl = "http://mooc1-2.chaoxing.com/mooc-ans/mooc2/work/task" +
                "?courseId=3&classId=2&cpi=7&workId=9&answerId=8&enc=a%2Bb&other=1",
        )

        val desktop = "https://mooc1-2.chaoxing.com/mooc-ans/mooc2/work/task" +
            "?courseId=3&classId=2&cpi=7&workId=9&answerId=8&enc=a%2Bb&other=1"
        assertEquals(desktop, desktopAssessmentUrl(item))
        assertTrue(isDesktopAssessmentUrl(desktop))
        val course = "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=3&clazzid=2&cpi=7&vc=1&ismooc2=1&v=2"
        assertNull(desktopAssessmentCourseFallback(desktop))
        assertEquals(course, desktopAssessmentCourseFallback(
            "https://mooc1.chaoxing.com/mooc-ans/mooc2/work/list?courseId=3&classId=2&cpi=7",
        ))
        assertNull(desktopAssessmentCourseFallback(course))
        assertTrue(isDesktopAssessmentUrl(course))
    }

    @Test
    fun mobileLinksCarryCourseAndAnswerContextToDesktop() {
        val work = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "作业",
            statusText = "做作业",
            taskUrl = "https://mooc1-api.chaoxing.com/work/phone/task-work" +
                "?courseId=3&clazzId=2&cpi=7&workId=9&workAnswerId=8&enc=a%2Bb&ut=s",
        )
        val base = "https://mooc1.chaoxing.com/mooc-ans"
        assertEquals(
            "$base/mooc2/work/task?courseId=3&classId=2&cpi=7&workId=9&answerId=8&enc=a%2Bb&ut=s",
            desktopAssessmentUrl(work, courseCpi = 999),
        )
        assertEquals(
            "$base/work/doHomeWorkNew?courseId=3&classId=2&cpi=7&workId=9",
            desktopAssessmentUrl(work.copy(taskUrl = work.taskUrl?.substringBefore("&workAnswerId"))),
        )
    }

    @Test
    fun detectsMobileHomeworkNavigationWithoutMatchingDesktopOrExams() {
        val base = "https://mooc1.chaoxing.com"
        assertTrue(isMobileHomeworkUrl("$base/mooc-ans/work/phone/doHomeWork?workId=1"))
        assertTrue(isMobileHomeworkUrl("$base/phone/moocAnalysis/workList?courseId=1"))
        assertFalse(isMobileHomeworkUrl("$base/mooc-ans/mooc2/work/task?workId=1"))
        assertFalse(isMobileHomeworkUrl("$base/exam/phone/task-exam?examId=1"))
    }

    @Test
    fun examsAndIncompleteLinksStayWithoutDesktopMapping() {
        val exam = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.EXAM,
            title = "期末考试",
            statusText = "未开始",
            courseId = 300001L,
            classId = 200001,
            taskUrl = "https://mooc1-api.chaoxing.com/exam/phone/task-exam?examId=8001",
        )
        assertNull(desktopAssessmentUrl(exam))

        val noId = ChaoxingAssessmentItem(
            kind = ChaoxingAssessmentKind.WORK,
            title = "作业",
            statusText = "做作业",
            taskUrl = "https://mooc1-api.chaoxing.com/work/phone/task-work",
        )
        assertNull(desktopAssessmentUrl(noId))
    }

    @Test
    fun lookalikeOrInsecureHostsAreRejected() {
        assertFalse(isAllowedAssessmentUrl("http://mooc1.chaoxing.com/work"))
        assertFalse(isAllowedAssessmentUrl("https://evilchaoxing.com/work"))
        assertFalse(isAllowedAssessmentUrl("https://chaoxing.com.evil.com/work"))
        assertFalse(isAllowedAssessmentUrl("https://example.com/"))
        assertFalse(isAllowedAssessmentUrl(""))
    }
}
