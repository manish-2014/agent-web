{
 :localqa1 {
            :resource-paths ["resources/dev" ]
            :dependencies  [[ring/ring-devel "1.12.1"]]
            }
 :test {
        :resource-paths ["resources/test"]
        :dependencies [[javax.servlet/servlet-api "2.5"]
                       [ring/ring-mock "0.3.2"]
                       [ring/ring-devel "1.12.1"]
                       ]


        }
 }