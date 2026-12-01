package com.atguigu.kmp.task;

import com.atguigu.kmp.service.KnowledgeImportTaskService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 知识导入后台轮询任务。
 */
@Slf4j
@Component
class KnowledgeImportPollingTask
{
    @Autowired
    private KnowledgeImportTaskService knowledgeImportTaskService;

    /**
     * 同步处理中任务，并清理长时间未绑定的待上传记录。
     *
     * |任务执行|---等待5秒---|任务执行|---等待5秒---|任务执行|
     * 表示“上一次执行结束后再等5 秒”。它不会机械地每 5 秒叠加一个新任务。
     */
    @Scheduled(fixedDelayString = "#{@kmpConfig.knowledgeImportPollIntervalMs}") //可以写表达式
    //@Scheduled(fixedDelay=5000) //直接写数值
    public void pollAndCleanImportTasks()
    {
        log.info("开始执行知识导入后台轮询");
        knowledgeImportTaskService.pollProcessingTasks();
//        knowledgeImportTaskService.removeExpiredPendingTasks();
        log.info("完成执行知识导入后台轮询");
    }
}
