// Stage View: always show 8 recent pipeline runs on the job page.
System.setProperty('com.cloudbees.workflow.rest.external.JobExt.maxRunsPerJob', '8')
System.clearProperty('org.jenkinsci.pipeline.stageview.disabledOnMainJobPage')
println 'martech stage-view: maxRunsPerJob=8, main page enabled'
