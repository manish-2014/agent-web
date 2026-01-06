(ns agent-web.handler-test
  (:require [clojure.test :refer :all]
            [ring.mock.request :as mock]
            [cheshire.core :as json]
            [agent-web.handler :refer :all]))

(defn- json-request [method uri body]
  (-> (mock/request method uri (json/generate-string body))
      (mock/content-type "application/json")))

(deftest test-app
  (testing "Projects API"
    (testing "POST /api/projects"
      (let [response (app (json-request :post "/api/projects" {:title "Test Project" :projectType "software"}))]
        (is (= (:status response) 201))))

    (testing "GET /api/projects"
      (let [response (app (mock/request :get "/api/projects"))]
        (is (= (:status response) 200)))))

  (testing "not-found route"
    (let [response (app (mock/request :get "/invalid"))]
      (is (= (:status response) 404)))))
